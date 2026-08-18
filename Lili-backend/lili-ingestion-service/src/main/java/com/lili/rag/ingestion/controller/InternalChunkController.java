package com.lili.rag.ingestion.controller;

import com.lili.rag.api.client.IngestionChunkClient;
import com.lili.rag.engine.elasticsearch.ElasticsearchChunkIndexService;
import com.lili.rag.ingestion.mapper.DocumentChunkMapper;
import com.lili.rag.ingestion.model.entity.DocumentChunkEntity;
import com.lili.rag.ingestion.vector.VectorIngestionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.CollectionUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * {@link IngestionChunkClient} 的服务端实现：切片与外部索引（Milvus / Elasticsearch）的唯一出入口。
 *
 * <h3>职责</h3>
 * <ul>
 *   <li>为 retrieval 提供切片正文回捞与邻居窗口扩展；</li>
 *   <li>为 knowledge 提供「删文档时连带清理切片 + 向量 + ES」的幂等指令。</li>
 * </ul>
 *
 * <h3>清理顺序</h3>
 * <p>
 * 先清 Milvus 向量与 ES 索引，再删 {@code document_chunks} 数据行。
 * 反过来会让外部索引失去可追溯的 chunkId 线索，变成永久孤儿数据。
 * 外部索引清理失败只告警不抛异常——DB 行仍会删掉，残留向量因文档已软删而无法被检索命中，
 * 由对账任务后续补偿。
 * </p>
 */
@Slf4j
@RestController
@RequestMapping("/internal/chunks")
public class InternalChunkController implements IngestionChunkClient {

    /** 单次批量回捞的切片上限，防止调用方拼出超长 IN 列表 */
    private static final int MAX_CHUNK_BATCH = 500;

    private final DocumentChunkMapper documentChunkMapper;
    private final VectorIngestionService vectorIngestionService;
    private final ElasticsearchChunkIndexService elasticsearchChunkIndexService;

    public InternalChunkController(DocumentChunkMapper documentChunkMapper,
                                   VectorIngestionService vectorIngestionService,
                                   ElasticsearchChunkIndexService elasticsearchChunkIndexService) {
        this.documentChunkMapper = documentChunkMapper;
        this.vectorIngestionService = vectorIngestionService;
        this.elasticsearchChunkIndexService = elasticsearchChunkIndexService;
    }

    /**
     * 按切片 ID 批量回捞可用于问答的切片。
     * <p>
     * 返回扁平 Map 而非实体，是为了让 retrieval 侧的取值代码与单体时代完全一致
     * （SQL 里 JOIN 了 documents 补 fileName 等字段，不属于任何单一实体）。
     * </p>
     */
    @Override
    public List<Map<String, Object>> selectQaReadyChunksByIds(Long groupId, List<Long> chunkIds) {
        if (groupId == null || groupId <= 0 || CollectionUtils.isEmpty(chunkIds)) {
            return List.of();
        }
        List<Long> ids = chunkIds.size() > MAX_CHUNK_BATCH ? chunkIds.subList(0, MAX_CHUNK_BATCH) : chunkIds;
        List<Map<String, Object>> rows = documentChunkMapper.selectQaReadyChunksByIds(groupId, ids);
        return rows == null ? List.of() : rows;
    }

    /** 读取某文档下全部就绪切片（按 chunkIndex 升序），供邻居窗口扩展与全局遍历使用 */
    @Override
    public List<DocumentChunkEntity> selectReadyActiveChunksByDocumentId(Long groupId, Long documentId) {
        if (groupId == null || groupId <= 0 || documentId == null || documentId <= 0) {
            return List.of();
        }
        List<DocumentChunkEntity> chunks =
                documentChunkMapper.selectReadyActiveChunksByDocumentId(groupId, documentId);
        return chunks == null ? List.of() : chunks;
    }

    /**
     * 清理某文档的切片、向量与 ES 索引。
     * <p>
     * 幂等：重复调用只会命中 0 行 / 删除不存在的索引，不会报错。
     * {@code ingestion_jobs} 刻意保留——那是处理过程的审计轨迹，
     * 文档删除后仍有排障价值，且不参与任何检索。
     * </p>
     */
    @Override
    public void purgeDocument(Long documentId) {
        if (documentId == null || documentId <= 0) {
            return;
        }
        log.info("开始清理文档的切片与外部索引: documentId={}", documentId);
        safePurgeVectors(documentId);
        safePurgeEsIndex(documentId);
        int removed = documentChunkMapper.deleteByDocumentId(documentId);
        log.info("文档切片与外部索引清理完成: documentId={}, removedChunks={}", documentId, removed);
    }

    /** 删除文档向量；失败仅告警，不阻断后续清理 */
    private void safePurgeVectors(Long documentId) {
        try {
            vectorIngestionService.deleteDocumentVectors(documentId);
        } catch (RuntimeException ex) {
            log.warn("清理向量失败（需对账补偿）: documentId={}, reason={}", documentId, ex.getMessage());
        }
    }

    /** 删除 ES 切片索引；失败仅告警 */
    private void safePurgeEsIndex(Long documentId) {
        try {
            elasticsearchChunkIndexService.deleteDocumentChunks(documentId);
        } catch (RuntimeException ex) {
            log.warn("清理 ES 索引失败（需对账补偿）: documentId={}, reason={}", documentId, ex.getMessage());
        }
    }
}
