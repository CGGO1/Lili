package com.lili.rag.document.controller;

import com.lili.rag.api.client.KnowledgeDocumentClient;
import com.lili.rag.api.dto.DocumentStatusUpdateDTO;
import com.lili.rag.document.mapper.DocumentMapper;
import com.lili.rag.document.model.entity.DocumentEntity;
import com.lili.rag.document.service.DocumentPermissionService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * {@link KnowledgeDocumentClient} 的服务端实现：{@code documents} 表的唯一写入口。
 *
 * <h3>为什么必须存在这层</h3>
 * <p>
 * 拆分后 {@code documents} 表的属主是 knowledge-service。ingestion 需要读取待处理文档、
 * 回写 ETL 结果，retrieval 需要做可见性过滤与全局遍历，identity 删除群组前需要确认文档已清空——
 * 这些跨服务需求全部收敛到本 Controller，杜绝其它服务直连本表。
 * </p>
 *
 * <h3>安全边界</h3>
 * <p>
 * {@code /internal/**} 不由网关对外暴露，仅供集群内调用。这里<b>不读取当前登录用户</b>，
 * 权限相关参数（如 userId）一律由调用方显式传入并在本服务重新计算结论。
 * </p>
 */
@Slf4j
@RestController
@RequestMapping("/internal/documents")
public class InternalDocumentController implements KnowledgeDocumentClient {

    /** 全局遍历允许的最大返回条数，服务端硬上限，防止调用方传入超大 limit 拖垮数据库 */
    private static final int MAX_READY_DOCUMENT_LIMIT = 200;
    /** 批量按 ID 查询的最大条数 */
    private static final int MAX_BATCH_SIZE = 500;

    private final DocumentMapper documentMapper;
    private final DocumentPermissionService documentPermissionService;

    public InternalDocumentController(DocumentMapper documentMapper,
                                      DocumentPermissionService documentPermissionService) {
        this.documentMapper = documentMapper;
        this.documentPermissionService = documentPermissionService;
    }

    /** 按 ID + 群组读取文档，天然带群组隔离；不存在或已软删返回 null */
    @Override
    public DocumentEntity getByIdAndGroupId(Long documentId, Long groupId) {
        if (documentId == null || documentId <= 0 || groupId == null || groupId <= 0) {
            return null;
        }
        return documentMapper.selectByIdAndGroupId(documentId, groupId);
    }

    /**
     * 回写文档处理结果。
     * <p>
     * 采用「选择性更新 + 可选前置状态校验」：
     * {@code expectedStatus} 非空时会加入 WHERE 条件，实现乐观并发控制——
     * 若文档状态已被其它流程改写（例如用户在 ETL 期间删除并重传），更新影响行数为 0，
     * 调用方据此感知冲突而不是盲目覆盖。
     * </p>
     * <p>
     * 末尾无条件设置 {@code updated_at}，保证「DTO 全空」时语句依然合法，
     * 且行存在即返回 1 —— 与单体时代 {@code update(...)} 的行为保持一致，
     * 避免 ETL 把「预览文本为空」误判成「写入失败」。
     * </p>
     */
    @Override
    public Integer updateStatus(Long documentId, DocumentStatusUpdateDTO request) {
        if (documentId == null || documentId <= 0 || request == null) {
            return 0;
        }
        LambdaUpdateWrapper<DocumentEntity> update = new LambdaUpdateWrapper<DocumentEntity>()
                .eq(DocumentEntity::getId, documentId)
                .eq(DocumentEntity::getDeleted, false);

        if (StringUtils.hasText(request.getExpectedStatus())) {
            update.eq(DocumentEntity::getStatus, request.getExpectedStatus());
        }
        if (StringUtils.hasText(request.getStatus())) {
            update.set(DocumentEntity::getStatus, request.getStatus());
            // 状态与失败原因绑定：翻到 READY 时 failureReason 为 null，正好把上次的报错抹掉
            update.set(DocumentEntity::getFailureReason, request.getFailureReason());
        } else if (request.getFailureReason() != null) {
            update.set(DocumentEntity::getFailureReason, request.getFailureReason());
        }
        if (request.getPreviewText() != null) {
            update.set(DocumentEntity::getPreviewText, request.getPreviewText());
        }
        if (request.isTouchProcessedAt()) {
            update.set(DocumentEntity::getProcessedAt, LocalDateTime.now());
        }
        update.set(DocumentEntity::getUpdatedAt, LocalDateTime.now());

        int updated = documentMapper.update(null, update);
        if (updated == 0) {
            log.warn("文档状态回写未命中任何行: documentId={}, status={}, expectedStatus={}",
                    documentId, request.getStatus(), request.getExpectedStatus());
        }
        return updated;
    }

    /**
     * 用户在群组内可见的文档 ID 集合（自己上传的 + 被显式授权的）。
     * <p>
     * 这里刻意不做「系统管理员放行全部」的判断：管理员场景由调用方
     * （retrieval 的 {@code resolveVisibleDocumentIds}）提前短路为「不过滤」，
     * 本接口只回答「这个 userId 被授权了哪些文档」这一个事实问题。
     * </p>
     */
    @Override
    public Set<Long> getVisibleDocumentIds(Long groupId, Long userId) {
        if (groupId == null || groupId <= 0 || userId == null || userId <= 0) {
            return Set.of();
        }
        return documentPermissionService.getVisibleDocumentIds(groupId, userId);
    }

    /** 批量按 ID 读取文档元数据，用于检索结果回填标题等展示字段 */
    @Override
    public List<DocumentEntity> listByIds(Long groupId, List<Long> documentIds) {
        if (groupId == null || groupId <= 0 || CollectionUtils.isEmpty(documentIds)) {
            return List.of();
        }
        List<Long> ids = documentIds.size() > MAX_BATCH_SIZE
                ? documentIds.subList(0, MAX_BATCH_SIZE)
                : documentIds;
        return documentMapper.selectList(new LambdaQueryWrapper<DocumentEntity>()
                .eq(DocumentEntity::getGroupId, groupId)
                .eq(DocumentEntity::getDeleted, false)
                .in(DocumentEntity::getId, ids));
    }

    /**
     * 列出群组内 READY 且未删除的文档，供 retrieval 的全局遍历兜底检索使用。
     * <p>
     * {@code documentIds} 为空列表表示<b>不做文档级过滤</b>；
     * 「用户无任何可见文档」这一语义由调用方在发起请求前直接短路，不会走到这里。
     * </p>
     */
    @Override
    public List<DocumentEntity> listReadyDocuments(Long groupId, Integer limit, List<Long> documentIds) {
        if (groupId == null || groupId <= 0) {
            return List.of();
        }
        int effectiveLimit = (limit == null || limit <= 0)
                ? MAX_READY_DOCUMENT_LIMIT
                : Math.min(limit, MAX_READY_DOCUMENT_LIMIT);

        LambdaQueryWrapper<DocumentEntity> wrapper = new LambdaQueryWrapper<DocumentEntity>()
                .eq(DocumentEntity::getGroupId, groupId)
                .eq(DocumentEntity::getStatus, "READY")
                .eq(DocumentEntity::getDeleted, false);
        if (!CollectionUtils.isEmpty(documentIds)) {
            wrapper.in(DocumentEntity::getId, documentIds);
        }
        // LIMIT 走 last()：与单体时代一致，避免为一次兜底查询引入分页插件依赖
        wrapper.orderByAsc(DocumentEntity::getId).last("LIMIT " + effectiveLimit);
        return documentMapper.selectList(wrapper);
    }

    /**
     * 群组下活跃文档数，供 identity 删除群组前做前置校验。
     * <p>
     * 正常返回真实计数；只有 knowledge 整体不可达时，调用方才会从 Fallback 拿到 {@code -1}。
     * </p>
     */
    @Override
    public Long countActiveDocuments(Long groupId) {
        if (groupId == null || groupId <= 0) {
            return 0L;
        }
        return documentMapper.countActiveDocumentsByGroupId(groupId);
    }
}
