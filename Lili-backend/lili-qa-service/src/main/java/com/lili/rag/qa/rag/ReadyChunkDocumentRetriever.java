package com.lili.rag.qa.rag;

import com.lili.rag.api.client.RetrievalClient;
import com.lili.rag.api.dto.EvidenceBundleDTO;
import com.lili.rag.api.dto.EvidenceDocumentDTO;
import com.lili.rag.api.dto.RetrievalRequestDTO;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.common.security.AuthenticatedUser;
import com.lili.rag.common.security.UserContext;
import com.lili.rag.metrics.collector.MatchUsageCollector;
import com.lili.rag.metrics.model.dto.MatchUsageRecordDTO;
import com.lili.rag.qa.model.EvidenceLevel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 文档检索器，实现 Spring AI 的 {@link DocumentRetriever} 接口。
 *
 * <h3>拆分后的定位</h3>
 * <p>
 * 单体时代本类直接持有 {@code HybridChunkRetrievalService}，在同一 JVM 内完成
 * Milvus 向量召回 + ES 关键词召回 + RRF 融合 + rerank 精排。
 * 服务拆分后，这套重计算能力整体归属 <b>retrieval-service</b>，
 * 本类退化为「远程检索代理」：把请求编码为 {@link RetrievalRequestDTO}
 * 经 {@link RetrievalClient} 发往 {@code /internal/retrieval/hybrid}，
 * 再把回包 {@link EvidenceBundleDTO} 还原为进程内的 {@link RetrievedEvidenceBundle}。
 * </p>
 *
 * <h3>为什么保留原类名与方法签名</h3>
 * <p>
 * {@code QaChatService} / {@code QaRetrievalService} / {@code QaChatClientConfiguration}
 * 依赖的是「按 groupId + question 取证据」这一语义，而非取证据的物理方式。
 * 保持签名不变可以让 RAG 装配链路零改动，也便于将来在本地缓存命中时旁路远程调用。
 * </p>
 *
 * <h3>降级语义</h3>
 * <p>
 * retrieval-service 不可用时，{@code RetrievalClientFallback} 返回
 * {@link EvidenceBundleDTO#empty()}，最终表现为 {@link EvidenceLevel#NONE} + 拒答提示。
 * 这是刻意为之：RAG 场景下「无证据拒答」远比「凭参数化知识硬答」安全。
 * </p>
 */
@Slf4j
@Component
public class ReadyChunkDocumentRetriever implements DocumentRetriever {

    /** 默认返回的检索结果数量 */
    private static final int DEFAULT_TOP_K = 5;
    /** 上下文中群组 ID 的键名 */
    private static final String GROUP_ID_CONTEXT_KEY = "groupId";
    /** 上下文中预取文档列表的键名，用于避免同一轮问答内重复检索 */
    public static final String PREFETCHED_DOCUMENTS_CONTEXT_KEY = "qaRetrievedDocuments";

    /** 检索服务远程客户端（retrieval-service 属主） */
    private final RetrievalClient retrievalClient;
    /** 每次检索返回的最大证据条数 */
    private final int topK;
    /** 检索匹配度采集器（旁路、异步；为 null 时跳过埋点） */
    private final MatchUsageCollector matchUsageCollector;

    /**
     * 主构造函数（Spring 注入），使用默认 topK。
     *
     * @param retrievalClient 检索服务远程客户端
     * @param matchUsageCollector 检索匹配度采集器
     */
    @Autowired
    public ReadyChunkDocumentRetriever(RetrievalClient retrievalClient, MatchUsageCollector matchUsageCollector) {
        this(retrievalClient, matchUsageCollector, DEFAULT_TOP_K);
    }

    /**
     * 构造函数，支持自定义 topK（不注入采集器，用于测试或本地旁路场景）。
     *
     * @param retrievalClient 检索服务远程客户端
     * @param topK            每次检索返回的最大证据条数，非正值回落为默认值
     */
    public ReadyChunkDocumentRetriever(RetrievalClient retrievalClient, int topK) {
        this(retrievalClient, null, topK > 0 ? topK : DEFAULT_TOP_K);
    }

    /**
     * 全参构造函数。
     *
     * @param retrievalClient      检索服务远程客户端
     * @param matchUsageCollector  检索匹配度采集器（可为 null）
     * @param topK                 每次检索返回的最大证据条数，非正值回落为默认值
     */
    private ReadyChunkDocumentRetriever(RetrievalClient retrievalClient, MatchUsageCollector matchUsageCollector, int topK) {
        this.retrievalClient = retrievalClient;
        this.matchUsageCollector = matchUsageCollector;
        this.topK = topK > 0 ? topK : DEFAULT_TOP_K;
    }

    /**
     * 实现 {@link DocumentRetriever} 接口，供 RAG 顾问调用。
     * <p>优先使用上下文中的预取文档，否则发起远程检索。</p>
     *
     * @param query 检索请求，包含问题文本和上下文（groupId 等）
     * @return 检索到的文档列表
     */
    @Override
    public List<Document> retrieve(Query query) {
        Query validQuery = requireQuery(query);
        Long groupId = requireGroupId(validQuery);
        List<Document> prefetchedDocuments = readPrefetchedDocuments(validQuery);
        if (prefetchedDocuments != null) {
            return prefetchedDocuments;
        }
        return retrieve(groupId, validQuery.text());
    }

    /**
     * 指定群组和问题执行检索，返回文档列表。
     *
     * @param groupId  群组 ID
     * @param question 用户问题
     * @return 检索到的文档列表
     */
    public List<Document> retrieve(Long groupId, String question) {
        return retrieveEvidence(groupId, question).documents();
    }

    /**
     * 指定群组和问题执行检索，返回包含证据等级的完整检索结果。
     *
     * @param groupId  群组 ID
     * @param question 用户问题
     * @return 检索证据束；远程不可用或无命中时返回 {@link RetrievedEvidenceBundle#empty()}
     */
    public RetrievedEvidenceBundle retrieveEvidence(Long groupId, String question) {
        if (groupId == null || groupId <= 0) {
            throw new BusinessException("groupId 非法");
        }
        if (!StringUtils.hasText(question)) {
            return RetrievedEvidenceBundle.empty();
        }
        RetrievalRequestDTO request = RetrievalRequestDTO.builder()
                .question(question.trim())
                .groupId(groupId)
                .userId(currentUserId())
                .topK(topK)
                .build();
        long startNano = System.nanoTime();
        EvidenceBundleDTO response = retrievalClient.retrieve(request);
        RetrievedEvidenceBundle bundle = toBundle(response);
        long latencyMs = (System.nanoTime() - startNano) / 1_000_000;
        recordMatchUsage(groupId, question, bundle, latencyMs);
        return bundle;
    }

    /**
     * 读取当前登录用户 ID，供 retrieval-service 做文档级权限过滤。
     * <p>无用户上下文（内部任务）时返回 {@code null}，由检索侧按其既有策略处理。</p>
     */
    private Long currentUserId() {
        AuthenticatedUser currentUser = UserContext.get();
        return currentUser == null ? null : currentUser.userId();
    }

    /** 把传输态证据束还原为进程内证据束 */
    private RetrievedEvidenceBundle toBundle(EvidenceBundleDTO response) {
        if (response == null || response.getDocuments() == null || response.getDocuments().isEmpty()) {
            return RetrievedEvidenceBundle.empty();
        }
        List<Document> documents = new ArrayList<>(response.getDocuments().size());
        for (EvidenceDocumentDTO dto : response.getDocuments()) {
            Document document = toDocument(dto);
            if (document != null) {
                documents.add(document);
            }
        }
        if (documents.isEmpty()) {
            return RetrievedEvidenceBundle.empty();
        }
        EvidenceLevel level = response.getEvidenceLevel() == null
                ? EvidenceLevel.NONE
                : response.getEvidenceLevel();
        return new RetrievedEvidenceBundle(documents, level, response.getEvidenceGuidance());
    }

    /**
     * 旁路记录本次检索的匹配度（异步、容错）。
     * <p>从返回证据束的元数据中提取归一化匹配分与检索来源分布，统计写入失败仅记日志。</p>
     */
    private void recordMatchUsage(Long groupId, String question, RetrievedEvidenceBundle bundle, long latencyMs) {
        if (matchUsageCollector == null) {
            return;
        }
        try {
            List<Document> documents = bundle.documents();
            int evidenceCount = documents == null ? 0 : documents.size();
            double topScore = 0D;
            double sumScore = 0D;
            double minScore = 0D;
            int bothSource = 0;
            int vectorSource = 0;
            int keywordSource = 0;
            if (evidenceCount > 0) {
                minScore = Double.MAX_VALUE;
                for (Document doc : documents) {
                    Map<String, Object> meta = doc.getMetadata();
                    Object scoreObj = meta == null ? null : meta.get("score");
                    double score = (scoreObj instanceof Number number) ? number.doubleValue() : 0D;
                    sumScore += score;
                    topScore = Math.max(topScore, score);
                    minScore = Math.min(minScore, score);
                    Object sourceObj = meta == null ? null : meta.get("retrievalSource");
                    String source = sourceObj == null ? "" : sourceObj.toString();
                    if ("BOTH".equals(source)) {
                        bothSource++;
                    } else if ("VECTOR".equals(source)) {
                        vectorSource++;
                    } else if ("KEYWORD".equals(source)) {
                        keywordSource++;
                    }
                }
            }
            MatchUsageRecordDTO dto = MatchUsageRecordDTO.builder()
                    .groupId(groupId)
                    .questionLength(question == null ? 0 : question.length())
                    .topK(topK)
                    .evidenceCount(evidenceCount)
                    .evidenceLevel(bundle.evidenceLevel() == null ? "NONE" : bundle.evidenceLevel().name())
                    .recallHit(evidenceCount > 0)
                    .topScore(evidenceCount > 0 ? topScore : null)
                    .avgScore(evidenceCount > 0 ? (sumScore / evidenceCount) : null)
                    .minScore(evidenceCount > 0 ? minScore : null)
                    .bothSourceCount(bothSource)
                    .vectorCount(vectorSource)
                    .keywordCount(keywordSource)
                    .latencyMs(latencyMs)
                    .build();
            matchUsageCollector.record(dto);
        } catch (Exception e) {
            log.warn("检索匹配度埋点记录失败(已忽略): {}", e.getMessage());
        }
    }

    /** 单条证据 DTO -> Spring AI Document；正文为空的条目直接丢弃 */
    private Document toDocument(EvidenceDocumentDTO dto) {
        if (dto == null || !StringUtils.hasText(dto.getText())) {
            return null;
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (dto.getMetadata() != null) {
            metadata.putAll(dto.getMetadata());
        }
        if (dto.getScore() != null) {
            metadata.putIfAbsent("score", dto.getScore());
        }
        return Document.builder()
                .id(StringUtils.hasText(dto.getId()) ? dto.getId() : String.valueOf(metadata.get("chunkId")))
                .text(dto.getText())
                .metadata(metadata)
                .build();
    }

    /** 校验检索请求非空 */
    private Query requireQuery(Query query) {
        if (query == null) {
            throw new BusinessException("检索请求不能为空");
        }
        return query;
    }

    /** 从检索上下文中提取并校验 groupId */
    private Long requireGroupId(Query query) {
        Object groupId = query.context().get(GROUP_ID_CONTEXT_KEY);
        if (groupId instanceof Number number) {
            return requirePositiveGroupId(number.longValue());
        }
        if (groupId instanceof String text && StringUtils.hasText(text)) {
            try {
                return requirePositiveGroupId(Long.parseLong(text.trim()));
            } catch (NumberFormatException exception) {
                throw new BusinessException("检索上下文中的 groupId 非法", exception);
            }
        }
        throw new BusinessException("检索上下文缺少 groupId");
    }

    /** 尝试从上下文中读取预取的文档列表，若不存在则返回 {@code null} */
    private List<Document> readPrefetchedDocuments(Query query) {
        Object documents = query.context().get(PREFETCHED_DOCUMENTS_CONTEXT_KEY);
        if (documents == null) {
            return null;
        }
        if (!(documents instanceof List<?> documentList)) {
            throw new BusinessException("检索上下文中的预取证据格式非法");
        }
        for (Object document : documentList) {
            if (!(document instanceof Document)) {
                throw new BusinessException("检索上下文中的预取证据格式非法");
            }
        }
        @SuppressWarnings("unchecked")
        List<Document> castedDocuments = (List<Document>) documentList;
        return List.copyOf(castedDocuments);
    }

    /** 校验 groupId 为正数 */
    private Long requirePositiveGroupId(long groupId) {
        if (groupId <= 0) {
            throw new BusinessException("groupId 非法");
        }
        return groupId;
    }
}
