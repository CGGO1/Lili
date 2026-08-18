package com.lili.rag.ai.rerank;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于本地 TEI 的 <b>bge-reranker-v2-m3</b> 重排序器。
 * <p>
 * TEI 暴露 OpenAI 兼容的 {@code /rerank} 端点，对「query + 候选文档」做精细相关性打分，
 * 用于混合检索（向量 + 关键词 RRF 融合）之后的二次精排，显著提升最终召回质量。
 * </p>
 * <p>
 * <b>调用契约：</b>
 * <pre>
 * POST {baseUrl}/rerank
 * { "model": "...", "query": "...", "texts": [...], "return_documents": false, "top_n": N }
 * → { "results": [ { "index": 0, "score": 0.87 }, ... ] }
 * </pre>
 * </p>
 * <p>
 * <b>失败语义：</b>网络/解析异常以 {@link RuntimeException} 抛出，由调用方降级为原有 RRF 排序，
 * 绝不阻断检索主链路。
 * </p>
 */
@Component
@Slf4j
public class DocumentReranker {

    /** TEI(bge-reranker) 服务地址，如 http://localhost:8081 */
    private final String baseUrl;

    /** 重排序模型名 */
    private final String model;

    /** JSON 序列化工具 */
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 复用连接的 HTTP 客户端 */
    private final RestTemplate restTemplate;

    /**
     * 构造重排序器，注入 TEI 地址与模型名，并配置 3s 连接 / 10s 读取超时。
     *
     * @param teiBaseUrl TEI rerank 服务 base-url
     * @param model      重排序模型标识
     */
    public DocumentReranker(
            @Value("${lili.ai.reranker.tei-base-url:http://localhost:8082}") String teiBaseUrl,
            @Value("${lili.ai.reranker.model:BAAI/bge-reranker-v2-m3}") String model) {
        this.baseUrl = teiBaseUrl;
        this.model = model;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 对候选文档按 query 相关性重排序。
     *
     * @param query     用户问题
     * @param documents 候选文档文本列表（顺序即返回的下标）
     * @param topN      返回的最大结果数（超过候选总数时取候选总数）
     * @return 候选下标 → 相关性分数的映射（分数范围约 [0, 1]）
     * @throws RuntimeException 调用或解析失败时抛出
     */
    public Map<Integer, Double> rerank(String query, List<String> documents, int topN) {
        if (documents == null || documents.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("query", query);
        body.put("texts", documents);
        body.put("return_documents", false);
        body.put("top_n", Math.max(1, Math.min(topN, documents.size())));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);
        String url = baseUrl.replaceAll("/+$", "") + "/rerank";

        try {
            org.springframework.http.ResponseEntity<String> response =
                    restTemplate.postForEntity(url, entity, String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                throw new RuntimeException("rerank 调用失败，HTTP " + response.getStatusCode());
            }
            JsonNode root = objectMapper.readTree(response.getBody());
            Map<Integer, Double> result = new LinkedHashMap<>();
            JsonNode results = root.path("results");
            if (results.isArray()) {
                for (JsonNode item : results) {
                    int index = item.path("index").asInt(-1);
                    double score = item.path("score").asDouble(0D);
                    if (index >= 0) {
                        result.put(index, score);
                    }
                }
            }
            return result;
        } catch (java.io.IOException exception) {
            throw new RuntimeException("rerank 响应解析失败", exception);
        }
    }
}
