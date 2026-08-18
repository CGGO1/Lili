package com.lili.rag.api.client;

import com.lili.rag.api.ServiceNames;
import com.lili.rag.ingestion.model.entity.DocumentChunkEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

/**
 * 切片与向量索引的对内契约，由 ingestion-service 实现。
 * <p>
 * 调用方：retrieval-service（按 ID 回捞切片正文、邻居窗口扩展）、
 * knowledge-service（删除文档时连带清理切片与向量）。
 * </p>
 */
@FeignClient(
        name = ServiceNames.INGESTION,
        contextId = "ingestionChunkClient",
        path = "/internal/chunks",
        fallbackFactory = IngestionChunkClientFallback.class
)
public interface IngestionChunkClient {

    /**
     * 按切片 ID 批量回捞「可用于问答」的切片（已过滤 READY + 未失效）。
     *
     * @return 每行为一个扁平 Map，键与单体时代的 Mapper 返回保持一致，避免调用方改造
     */
    @PostMapping("/qa-ready")
    List<Map<String, Object>> selectQaReadyChunksByIds(@RequestParam("groupId") Long groupId,
                                                       @RequestBody List<Long> chunkIds);

    /**
     * 读取某文档下全部就绪切片，用于邻居窗口扩展。
     */
    @GetMapping("/ready-active")
    List<DocumentChunkEntity> selectReadyActiveChunksByDocumentId(@RequestParam("groupId") Long groupId,
                                                                  @RequestParam("documentId") Long documentId);

    /**
     * 清理某文档的切片、向量与 ES 索引（幂等）。
     */
    @DeleteMapping("/documents/{documentId}")
    void purgeDocument(@PathVariable("documentId") Long documentId);
}
