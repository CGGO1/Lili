package com.lili.rag.api.client;

import com.lili.rag.ingestion.model.entity.DocumentChunkEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * {@link IngestionChunkClient} 的降级实现：读返回空、删只记日志。
 * <p>
 * 删除失败不抛异常是有意为之——文档主记录已删，残留切片会在下一次
 * 全量对账任务中被清理，不应因此让用户的删除操作失败。
 * </p>
 */
@Slf4j
@Component
public class IngestionChunkClientFallback implements FallbackFactory<IngestionChunkClient> {

    @Override
    public IngestionChunkClient create(Throwable cause) {
        log.error("ingestion-service 调用失败，切片查询降级为空结果: {}", cause.toString());
        return new IngestionChunkClient() {
            @Override
            public List<Map<String, Object>> selectQaReadyChunksByIds(Long groupId, List<Long> chunkIds) {
                return List.of();
            }

            @Override
            public List<DocumentChunkEntity> selectReadyActiveChunksByDocumentId(Long groupId, Long documentId) {
                return List.of();
            }

            @Override
            public void purgeDocument(Long documentId) {
                log.warn("切片清理请求未送达 ingestion-service，documentId={}，将由对账任务补偿", documentId);
            }
        };
    }
}
