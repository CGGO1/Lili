package com.lili.rag.api.client;

import com.lili.rag.api.dto.DocumentStatusUpdateDTO;
import com.lili.rag.document.model.entity.DocumentEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * {@link KnowledgeDocumentClient} 的降级实现。
 * <p>
 * 读操作返回空集（检索退化为「查不到证据」，比返回错误数据安全）；
 * 写操作返回 0 并留下 error 日志，由 ingestion 的 MQ 重试机制兜底。
 * </p>
 */
@Slf4j
@Component
public class KnowledgeDocumentClientFallback implements FallbackFactory<KnowledgeDocumentClient> {

    @Override
    public KnowledgeDocumentClient create(Throwable cause) {
        log.error("knowledge-service 调用失败，文档查询降级为空结果: {}", cause.toString());
        return new KnowledgeDocumentClient() {
            @Override
            public DocumentEntity getByIdAndGroupId(Long documentId, Long groupId) {
                return null;
            }

            @Override
            public Integer updateStatus(Long documentId, DocumentStatusUpdateDTO request) {
                return 0;
            }

            @Override
            public Set<Long> getVisibleDocumentIds(Long groupId, Long userId) {
                return Set.of();
            }

            @Override
            public List<DocumentEntity> listByIds(Long groupId, List<Long> documentIds) {
                return List.of();
            }

            @Override
            public List<DocumentEntity> listReadyDocuments(Long groupId, Integer limit, List<Long> documentIds) {
                return List.of();
            }

            @Override
            public Long countActiveDocuments(Long groupId) {
                // -1 表示「无法确认」，调用方据此拒绝执行破坏性操作（如删除群组）。
                // 此处不能返回 0：那会让 knowledge 宕机期间的群组删除绕过「必须先清空文档」的校验。
                return -1L;
            }
        };
    }
}
