package com.lili.rag.engine.vector;

import com.lili.rag.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

/**
 * 向量检索适配器，封装 Spring AI {@link VectorStore} 抽象层，
 * 提供基于语义相似度的文档切片召回能力。
 * <p>
 * <b>定位：</b>RAG 管道中「向量语义检索」路的统一入口。
 * 底层向量数据库通过 Spring AI 的 {@link VectorStore} 接口屏蔽差异，
 * 当前且唯一的向量后端为 <b>Milvus</b>（集合 {@code lili_document_chunks}，1024 维 / COSINE / IVF_FLAT），
 * 调用方只依赖本适配器，不感知底层实现。
 * </p>
 * <p>
 * <b>安全约束：</b>
 * <ul>
 *   <li>检索请求通过 {@code FilterExpression} 强制添加 {@code groupId} 过滤，
 *       确保只搜索当前群组内的文档切片。</li>
 *   <li>结果返回后二次校验每条结果的 {@code groupId}，
 *       若与请求不一致则抛出异常（防御式编程，杜绝向量数据库 Bug 导致的数据泄露）。</li>
 * </ul>
 * <p>
 * <b>元数据兼容性：</b>{@link #requireLong} 和 {@link #requireInteger} 同时兼容
 * {@link Number} 和 {@link String} 两种类型的元数据值，
 * 适配不同向量数据库驱动可能产生的类型差异。
 *
 * @author Lili-RAG Team
 * @see VectorStore           Spring AI 向量存储抽象
 * @see VectorHit             检索命中结果记录
 */
@Component
@Slf4j
public class VectorRetrievalAdapter {

    /** Spring AI 向量存储实例，负责与底层向量库（Milvus）交互 */
    private final VectorStore vectorStore;

    /**
     * 通过构造注入接收 {@link VectorStore} Bean。
     *
     * @param vectorStore Spring AI 自动配置的向量存储实例
     */
    public VectorRetrievalAdapter(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
    }

    /**
     * 执行向量语义检索，返回与问题语义最相似的 topK 个文档切片。
     *
     * @param groupId  群组 ID，用于限定检索范围
     * @param question 用户问题文本（会被向量化后检索）
     * @param topK     返回的最大结果数
     * @return 语义最相似的切片列表，按相似度降序排列；无结果时返回空列表
     * @throws BusinessException 元数据缺失、格式非法或跨群组数据检测到时抛出
     */
    public List<VectorHit> search(Long groupId, String question, int topK) {
        long startNano = System.nanoTime();
        SearchRequest searchRequest = SearchRequest.builder()
                .query(question)
                .topK(topK)
                .filterExpression(new FilterExpressionBuilder().eq("groupId", groupId).build())
                .build();
        List<VectorHit> hits = vectorStore.similaritySearch(searchRequest).stream()
                .map(document -> toVectorHit(groupId, document))
                .toList();
        long elapsedMs = (System.nanoTime() - startNano) / 1_000_000;
        log.info("向量检索完成: groupId={}, topK={}, hitCount={}, elapsedMs={}",
                groupId, topK, hits.size(), elapsedMs);
        return hits;
    }

    /**
     * 将 Spring AI {@link Document} 转换为领域专用的 {@link VectorHit} 记录。
     */
    private VectorHit toVectorHit(Long expectedGroupId, Document document) {
        Map<String, Object> metadata = document.getMetadata();
        Long groupId = requireLong(metadata, "groupId");
        if (!expectedGroupId.equals(groupId)) {
            throw new BusinessException("向量检索返回了跨群组数据");
        }
        return new VectorHit(
                requireLong(metadata, "documentId"),
                requireLong(metadata, "chunkId"),
                requireInteger(metadata, "chunkIndex"),
                requireText(document.getText()),
                document.getScore() == null ? 0D : document.getScore()
        );
    }

    private Long requireLong(Map<String, Object> metadata, String key) {
        Object value = metadata.get(key);
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value instanceof String && StringUtils.hasText((String) value)) {
            try {
                return Long.parseLong(((String) value).trim());
            } catch (NumberFormatException exception) {
                throw new BusinessException("向量检索元数据格式非法: " + key, exception);
            }
        }
        throw new BusinessException("向量检索缺少必要元数据: " + key);
    }

    private Integer requireInteger(Map<String, Object> metadata, String key) {
        Object value = metadata.get(key);
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value instanceof String && StringUtils.hasText((String) value)) {
            try {
                return Integer.parseInt(((String) value).trim());
            } catch (NumberFormatException exception) {
                throw new BusinessException("向量检索元数据格式非法: " + key, exception);
            }
        }
        throw new BusinessException("向量检索缺少必要元数据: " + key);
    }

    private String requireText(String text) {
        if (!StringUtils.hasText(text)) {
            throw new BusinessException("向量检索返回空切片");
        }
        return text.trim();
    }

    /**
     * 向量检索的命中结果记录。
     */
    public record VectorHit(
            Long documentId,
            Long chunkId,
            Integer chunkIndex,
            String chunkText,
            double score
    ) {
    }
}
