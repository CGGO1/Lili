package com.lili.rag.api.client;

import com.lili.rag.api.ServiceNames;
import com.lili.rag.api.dto.DocumentStatusUpdateDTO;
import com.lili.rag.document.model.entity.DocumentEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Set;

/**
 * 文档元数据的对内契约，由 knowledge-service 实现。
 * <p>
 * 调用方：ingestion-service（读取待处理文档、回写处理状态）、
 * retrieval-service（可见文档过滤、标题回填）。
 * </p>
 */
@FeignClient(
        name = ServiceNames.KNOWLEDGE,
        contextId = "knowledgeDocumentClient",
        path = "/internal/documents",
        fallbackFactory = KnowledgeDocumentClientFallback.class
)
public interface KnowledgeDocumentClient {

    /**
     * 按 ID + 群组读取文档（群组维度隔离，防越权）。
     *
     * @return 文档实体，不存在返回 null
     */
    @GetMapping("/{documentId}")
    DocumentEntity getByIdAndGroupId(@PathVariable("documentId") Long documentId,
                                     @RequestParam("groupId") Long groupId);

    /**
     * 回写文档处理状态。
     *
     * @return 实际更新行数，0 表示状态已被其它流程改变（前置状态不匹配）
     */
    @PostMapping("/{documentId}/status")
    Integer updateStatus(@PathVariable("documentId") Long documentId,
                         @RequestBody DocumentStatusUpdateDTO request);

    /**
     * 查询用户在群组内可见的文档 ID 集合（已叠加文档级 ACL）。
     */
    @GetMapping("/visible-ids")
    Set<Long> getVisibleDocumentIds(@RequestParam("groupId") Long groupId,
                                    @RequestParam("userId") Long userId);

    /**
     * 批量按 ID 读取文档元数据。
     */
    @PostMapping("/batch")
    List<DocumentEntity> listByIds(@RequestParam("groupId") Long groupId,
                                   @RequestBody List<Long> documentIds);

    /**
     * 列出群组内处于 READY 状态的未删除文档，按 ID 升序，用于 retrieval 的全局遍历兜底检索。
     *
     * @param groupId     群组 ID
     * @param limit       最大返回条数（服务端会再夹一层上限，防止调用方传入超大值）
     * @param documentIds 可见文档白名单；<b>传空列表表示不做文档级过滤</b>
     *                    （调用方需自行区分「不过滤」与「无可见文档」两种语义，
     *                    后者应在调用前直接短路返回空结果）
     */
    @PostMapping("/ready")
    List<DocumentEntity> listReadyDocuments(@RequestParam("groupId") Long groupId,
                                            @RequestParam("limit") Integer limit,
                                            @RequestBody List<Long> documentIds);

    /**
     * 统计群组下未删除（活跃）文档数量，供 identity 在删除群组前做前置校验。
     * <p>
     * <b>降级语义特殊：</b>knowledge 不可用时返回 {@code -1}，
     * 表示「无法确认」。调用方必须把负数当作校验失败处理，
     * 绝不能等同于 0 —— 否则会在依赖不可用时误删仍有文档的群组。
     * </p>
     *
     * @return 活跃文档数；{@code -1} 表示 knowledge-service 不可用
     */
    @GetMapping("/active-count")
    Long countActiveDocuments(@RequestParam("groupId") Long groupId);
}
