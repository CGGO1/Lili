package com.lili.rag.api.client;

import com.lili.rag.api.ServiceNames;
import com.lili.rag.api.dto.EvidenceBundleDTO;
import com.lili.rag.api.dto.RetrievalRequestDTO;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 混合检索的对内契约，由 retrieval-service 实现。
 * <p>
 * 调用方：qa-service（RAG 问答取证）、assistant 知识库工具。
 * </p>
 */
@FeignClient(
        name = ServiceNames.RETRIEVAL,
        contextId = "retrievalClient",
        path = "/internal/retrieval",
        fallbackFactory = RetrievalClientFallback.class
)
public interface RetrievalClient {

    /**
     * 执行一次完整混合检索：查询规划 -> Milvus 向量召回 + ES 关键词召回 -> RRF 融合
     * -> bge-reranker 重排 -> 聚类与邻居窗口扩展 -> 证据充分性评估。
     */
    @PostMapping("/hybrid")
    EvidenceBundleDTO retrieve(@RequestBody RetrievalRequestDTO request);
}
