package com.lili.rag.qa.rag;

import com.lili.rag.common.enums.SystemRole;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.common.security.AuthenticatedUser;
import com.lili.rag.common.security.UserContext;
import com.lili.rag.api.client.IngestionChunkClient;
import com.lili.rag.api.client.KnowledgeDocumentClient;
import com.lili.rag.ingestion.model.entity.DocumentChunkEntity;
import com.lili.rag.document.model.entity.DocumentEntity;
import com.lili.rag.qa.model.QueryPlanStrategy;
import com.lili.rag.qa.model.EvidenceLevel;
import com.lili.rag.qa.model.QueryPlanResult;
import com.lili.rag.qa.service.QueryPlanningService;
import com.lili.rag.engine.elasticsearch.ElasticsearchChunkIndexService;
import com.lili.rag.engine.vector.VectorRetrievalAdapter;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.lili.rag.ai.rerank.DocumentReranker;
import com.lili.rag.common.cache.RetrievalCacheService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;

import java.time.Duration;

import java.util.*;

/**
 * 混合文档切片检索服务。
 * <p>
 * 核心检索引擎，融合向量语义检索和关键词检索两个通道，
 * 通过 RRF（Reciprocal Rank Fusion）算法融合排序，
 * 并支持邻居窗口扩展和证据充分度评估。
 * </p>
 * <h3>检索流程</h3>
 * <ol>
 * <li>查询规划：由 {@link QueryPlanningService} 分析问题并生成检索语句</li>
 * <li>双通道检索：向量检索 + 关键词检索</li>
 * <li>RRF 融合排序：合并两通道结果并按 RRF 评分排序</li>
 * <li>聚类分组：将连续的切片聚合为类簇</li>
 * <li>邻居窗口扩展：扩展上下文窗口以提供更完整的证据</li>
 * <li>证据充分度评估：根据检索结果评估证据质量</li>
 * </ol>
 */
@Service
@Slf4j
public class HybridChunkRetrievalService {

    /** 默认邻居窗口大小（向前向后各扩展的切片数） */
    private static final int DEFAULT_NEIGHBOR_WINDOW = 3;
    /** 每个检索通道返回的最大候选数 */
    private static final int CHANNEL_TOP_K = 50;
    /**
     * RRF 融合算法的 k 参数。
     * k=0 使排名靠前的切片获得更大权重，配合归一化产出有意义的 0~1 评分
     */
    private static final int RRF_K = 0;
    /** 全局遍历时最大拉取的文档数量，防范上下文超长 */
    private static final int MAX_GLOBAL_DOCUMENTS = 50;

    /** 向量检索适配器（Milvus） */
    private final VectorRetrievalAdapter vectorRetrievalAdapter;
    /** Elasticsearch 关键词检索服务 */
    private final ElasticsearchChunkIndexService elasticsearchChunkIndexService;
    /**
     * 切片远程客户端（ingestion-service 属主）。
     * <p>切片正文与邻居窗口不再直连 {@code chunks} 表，统一经 {@code /internal/chunks/**} 读取。</p>
     */
    private final IngestionChunkClient ingestionChunkClient;
    /** 查询规划服务 */
    private final QueryPlanningService queryPlanningService;
    /**
     * 文档远程客户端（knowledge-service 属主）。
     * <p>承担两件事：全局遍历时列举 READY 文档、检索阶段解析文档级可见性白名单。</p>
     */
    private final KnowledgeDocumentClient knowledgeDocumentClient;
    /** 邻居窗口大小 */
    private final int neighborWindow;

    /** reranker（bge-reranker-v2-m3），可选；为 null 时跳过精排 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DocumentReranker documentReranker;

    /** 检索结果缓存（Redis），可选；为 null 时跳过缓存 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private RetrievalCacheService retrievalCacheService;

    /** 服装外贸领域术语同义词扩展器，可选；为 null 时跳过扩展 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DomainSynonymExpander domainSynonymExpander;

    /** 是否启用 reranker 精排（失败自动降级为 RRF 排序） */
    @Value("${lili.rag.rerank.enabled:true}")
    private boolean rerankerEnabled;

    /** reranker 返回的最大候选数，用于限制 TEI 计算量 */
    @Value("${lili.ai.reranker.top-n:30}")
    private int rerankerTopN;

    /**
     * 证据相关性闸门阈值（ragent 风格 minRerankScore）。
     * <p>仅当 rerank 精排实际生效时生效：rerank 分数低于该值的候选块将被直接丢弃，
     * 避免用无关块参与作答，提升回答可信度。{@code <= 0} 表示关闭（保持现有行为）。</p>
     */
    @Value("${lili.rag.retrieval.min-rerank-score:-1.0}")
    private double minRerankScore;

    /**
     * 主构造函数（Spring 注入），使用默认邻居窗口。
     */
    @Autowired
    public HybridChunkRetrievalService(
            VectorRetrievalAdapter vectorRetrievalAdapter,
            ElasticsearchChunkIndexService elasticsearchChunkIndexService,
            IngestionChunkClient ingestionChunkClient,
            QueryPlanningService queryPlanningService,
            KnowledgeDocumentClient knowledgeDocumentClient) {
        this(vectorRetrievalAdapter, elasticsearchChunkIndexService, ingestionChunkClient, queryPlanningService,
                knowledgeDocumentClient, DEFAULT_NEIGHBOR_WINDOW);
    }

    /**
     * 构造函数，支持自定义邻居窗口大小。
     */
    public HybridChunkRetrievalService(
            VectorRetrievalAdapter vectorRetrievalAdapter,
            ElasticsearchChunkIndexService elasticsearchChunkIndexService,
            IngestionChunkClient ingestionChunkClient,
            QueryPlanningService queryPlanningService,
            KnowledgeDocumentClient knowledgeDocumentClient,
            int neighborWindow) {
        this.vectorRetrievalAdapter = vectorRetrievalAdapter;
        this.elasticsearchChunkIndexService = elasticsearchChunkIndexService;
        this.ingestionChunkClient = ingestionChunkClient;
        this.queryPlanningService = queryPlanningService;
        this.knowledgeDocumentClient = knowledgeDocumentClient;
        this.neighborWindow = Math.max(0, neighborWindow);
    }

    /**
     * 执行混合检索，返回包含证据文档和证据等级的完整检索结果。
     * <p>
     * 流程：查询规划 → 双通道检索 → RRF 融合排序 → 聚类分组 → 窗口扩展 → 证据评估。
     * </p>
     *
     * @param groupId  群组 ID，限定检索范围
     * @param question 用户问题
     * @param topK     返回的最大文档数
     * @return 检索证据束
     */
    public RetrievedEvidenceBundle retrieve(Long groupId, String question, int topK) {
        return retrieve(groupId, question, topK, null);
    }

    /**
     * 执行混合检索，并显式指定发起检索的用户身份。
     * <p>
     * 服务间调用（{@code /internal/retrieval/hybrid}）必须走本重载：
     * qa-service 在 SSE 推流 / {@code @Async} 线程中发起检索时，
     * {@code RequestContextHolder} 已失效，Feign 拦截器无法透传 {@code Authorization} 头，
     * 本进程的 {@link UserContext} 因此为空。若此时按「无用户上下文 = 不过滤」处理，
     * 就会把全群文档都吐回去——这是拆分过程中最容易被忽略的一处越权。
     * </p>
     *
     * @param callerUserId 调用方声明的用户 ID；为 {@code null} 时退回本地 {@link UserContext}
     */
    public RetrievedEvidenceBundle retrieve(Long groupId, String question, int topK, Long callerUserId) {
        long startNano = System.nanoTime();
        Long validGroupId = requirePositiveGroupId(groupId);
        String normalizedQuestion = requireQuestion(question);
        int validTopK = topK > 0 ? topK : 5;

        log.info("混合检索开始: groupId={}, topK={}, questionLength={}", validGroupId, validTopK,
                normalizedQuestion.length());

        // 文档级 ACL：仅在当前用户被显式授权（或自己上传）的文档范围内检索
        Set<Long> visibleDocumentIds = resolveVisibleDocumentIds(validGroupId, callerUserId);
        if (visibleDocumentIds != null && visibleDocumentIds.isEmpty()) {
            log.info("混合检索终止: 当前用户在该群组内无任何可见文档, groupId={}", validGroupId);
            return RetrievedEvidenceBundle.empty();
        }

        // 检索结果缓存（Redis，可选）：命中则直接返回，跳过向量 + 关键词 + rerank 全链路
        String cacheKey = "lili:retrieval:" + validGroupId + ":"
                + Integer.toHexString(Objects.hash(normalizedQuestion, visibleDocumentIds));
        if (retrievalCacheService != null) {
            var cached = retrievalCacheService.get(cacheKey, RetrievedEvidenceBundle.class);
            if (cached.isPresent()) {
                log.info("混合检索命中缓存: groupId={}, questionLength={}", validGroupId, normalizedQuestion.length());
                return cached.get();
            }
        }

        QueryPlanResult queryPlan = queryPlanningService.plan(normalizedQuestion);
        log.info("查询规划完成: groupId={}, strategy={}, queries={}", validGroupId, queryPlan.strategy(),
                queryPlan.queries());

        if (queryPlan.strategy() == QueryPlanStrategy.GLOBAL) {
            log.info("执行全局遍历检索: groupId={}", validGroupId);
            return retrieveGlobal(validGroupId, normalizedQuestion, visibleDocumentIds);
        }

        Map<Long, RetrievalCandidate> candidates = new LinkedHashMap<>();

        for (String plannedQuery : queryPlan.queries()) {
            List<String> queriesToRun = (domainSynonymExpander != null)
                    ? domainSynonymExpander.expand(plannedQuery)
                    : List.of(plannedQuery);
            for (String expandedQuery : queriesToRun) {
                mergeVectorHits(candidates, validGroupId, expandedQuery);
                mergeKeywordHits(candidates, validGroupId, expandedQuery);
            }
        }

        if (visibleDocumentIds != null) {
            int beforeFilter = candidates.size();
            candidates.values().removeIf(candidate -> !visibleDocumentIds.contains(candidate.documentId()));
            if (beforeFilter != candidates.size()) {
                log.info("文档权限过滤: groupId={}, 过滤前={}, 过滤后={}",
                        validGroupId, beforeFilter, candidates.size());
            }
        }

        long vectorHitCount = candidates.values().stream().filter(c -> c.vectorMatched).count();
        long keywordHitCount = candidates.values().stream().filter(c -> c.keywordMatched).count();
        log.info("双路检索完成: groupId={}, candidateCount={}, vectorHits={}, keywordHits={}",
                validGroupId, candidates.size(), vectorHitCount, keywordHitCount);

        if (candidates.isEmpty()) {
            long elapsedMs = (System.nanoTime() - startNano) / 1_000_000;
            log.info("混合检索结果为空: groupId={}, elapsedMs={}", validGroupId, elapsedMs);
            return RetrievedEvidenceBundle.empty();
        }

        List<RetrievalCandidate> sortedCandidates = candidates.values().stream()
                .sorted(Comparator
                        .comparingDouble(RetrievalCandidate::rankingScore).reversed()
                        .thenComparing(RetrievalCandidate::chunkId))
                .toList();

        // reranker 精排（可选）：在 RRF 融合结果之上用 bge-reranker-v2-m3 做二次相关性排序；
        // 失败时（reranker 未启用 / 服务不可用 / 调用异常）自动降级为原有 RRF 排序。
        List<RetrievalCandidate> orderedCandidates = sortedCandidates;
        Map<RetrievalCandidate, Double> rerankScoreByCandidate = Map.of();
        boolean rerankApplied = false;
        if (rerankerEnabled && documentReranker != null && !sortedCandidates.isEmpty()) {
            try {
                List<String> candidateTexts = sortedCandidates.stream()
                        .map(RetrievalCandidate::text)
                        .toList();
                Map<Integer, Double> rerankScores = documentReranker.rerank(
                        normalizedQuestion, candidateTexts, Math.min(rerankerTopN, sortedCandidates.size()));
                if (rerankScores != null && !rerankScores.isEmpty()) {
                    Map<RetrievalCandidate, Double> scoreByCandidate = new LinkedHashMap<>();
                    for (int i = 0; i < sortedCandidates.size(); i++) {
                        scoreByCandidate.put(sortedCandidates.get(i), rerankScores.getOrDefault(i, -1D));
                    }
                    orderedCandidates = sortedCandidates.stream()
                            .sorted(Comparator
                                    .comparingDouble((RetrievalCandidate c) ->
                                            scoreByCandidate.getOrDefault(c, -1D)).reversed()
                                    .thenComparing(Comparator.comparingDouble(RetrievalCandidate::rankingScore).reversed())
                                    .thenComparing(RetrievalCandidate::chunkId))
                            .toList();
                    rerankScoreByCandidate = scoreByCandidate;
                    rerankApplied = true;
                    log.info("rerank 精排已应用: groupId={}, candidates={}", validGroupId, orderedCandidates.size());
                }
            } catch (RuntimeException ex) {
                log.warn("rerank 调用失败，降级使用 RRF 排序: groupId={}, reason={}", validGroupId, ex.getMessage());
            }
        }

        // 证据相关性闸门（ragent 风格 minRerankScore）：rerank 已生效且阈值 > 0 时，
        // 丢弃 rerank 分数低于阈值的候选块，避免用无关块作答，提升回答可信度。
        if (rerankApplied && minRerankScore > 0D) {
            // rerankScoreByCandidate 在上方 try 块内被重新赋值，对 lambda 而言不是“有效 final”。
            // 在此快照到 final 局部，语义不变。
            final Map<RetrievalCandidate, Double> rerankScores = rerankScoreByCandidate;
            int before = orderedCandidates.size();
            orderedCandidates = orderedCandidates.stream()
                    .filter(candidate -> rerankScores.getOrDefault(candidate, -1D) >= minRerankScore)
                    .toList();
            log.info("证据相关性闸门已应用: groupId={}, before={}, after={}, minRerankScore={}",
                    validGroupId, before, orderedCandidates.size(), minRerankScore);
        }

        boolean preferDocumentCoverage = shouldPreferDocumentCoverage(normalizedQuestion);
        String coverageMode = preferDocumentCoverage ? "DOCUMENT_COVERAGE" : "RELEVANCE_ONLY";
        List<RetrievalCandidate> rankedCandidates = selectRankedCandidates(
                orderedCandidates,
                validTopK,
                preferDocumentCoverage);
        List<RetrievalCluster> rankedClusters = buildClusters(rankedCandidates);
        log.info("RRF融合排序完成: groupId={}, rankedCandidates={}, clusters={}",
                validGroupId, rankedCandidates.size(), rankedClusters.size());

        List<Long> chunkIds = rankedCandidates.stream().map(RetrievalCandidate::chunkId).toList();
        Map<Long, Map<String, Object>> rowByChunkId = indexRows(
                ingestionChunkClient.selectQaReadyChunksByIds(validGroupId, chunkIds));
        Map<Long, List<DocumentChunkEntity>> chunkWindowCache = new LinkedHashMap<>();
        List<Document> documents = new ArrayList<>();
        int evidenceIndex = 1;
        for (RetrievalCluster cluster : rankedClusters) {
            Map<String, Object> row = rowByChunkId.get(cluster.primaryChunkId());
            if (row == null) {
                continue;
            }
            Document document = toDocument("E" + evidenceIndex, row, cluster, chunkWindowCache, coverageMode);
            if (document == null) {
                continue;
            }
            documents.add(document);
            evidenceIndex++;
        }
        if (documents.isEmpty()) {
            long elapsedMs = (System.nanoTime() - startNano) / 1_000_000;
            log.info("混合检索证据组装为空: groupId={}, elapsedMs={}", validGroupId, elapsedMs);
            return RetrievedEvidenceBundle.empty();
        }
        EvidenceLevel evidenceLevel = evaluateEvidenceLevel(documents);
        long elapsedMs = (System.nanoTime() - startNano) / 1_000_000;
        log.info("混合检索完成: groupId={}, evidenceCount={}, evidenceLevel={}, elapsedMs={}",
                validGroupId, documents.size(), evidenceLevel, elapsedMs);
        RetrievedEvidenceBundle bundle =
                new RetrievedEvidenceBundle(documents, evidenceLevel, buildEvidenceGuidance(evidenceLevel));
        if (retrievalCacheService != null) {
            retrievalCacheService.put(cacheKey, bundle, Duration.ofMinutes(10));
        }
        return bundle;
    }

    /**
     * 执行全局遍历检索，提取群组内所有 READY 状态文档的首个切片。
     *
     * @param visibleDocumentIds 当前用户可见的文档 ID 集合，{@code null} 表示不做过滤（系统管理员 / 无用户上下文）
     */
    private RetrievedEvidenceBundle retrieveGlobal(Long groupId, String question, Set<Long> visibleDocumentIds) {
        // 空列表 = 不做文档级过滤；「无任何可见文档」在下方提前短路，二者语义不可混淆
        List<Long> documentIdFilter = List.of();
        if (visibleDocumentIds != null) {
            if (visibleDocumentIds.isEmpty()) {
                log.info("全局遍历检索: 当前用户在该群组内无任何可见文档, groupId={}", groupId);
                return RetrievedEvidenceBundle.empty();
            }
            documentIdFilter = List.copyOf(visibleDocumentIds);
        }
        List<DocumentEntity> docs = knowledgeDocumentClient.listReadyDocuments(
                groupId, MAX_GLOBAL_DOCUMENTS, documentIdFilter);

        if (docs == null || docs.isEmpty()) {
            log.info("全局遍历检索: 知识库中无可用文档");
            return RetrievedEvidenceBundle.empty();
        }

        List<Document> documents = new ArrayList<>();
        int evidenceIndex = 1;

        for (DocumentEntity doc : docs) {
            List<DocumentChunkEntity> activeChunks =
                    ingestionChunkClient.selectReadyActiveChunksByDocumentId(groupId, doc.getId());
            if (activeChunks == null || activeChunks.isEmpty()) {
                continue;
            }
            
            DocumentChunkEntity primaryChunk = activeChunks.stream()
                    .filter(c -> c.getChunkIndex() != null && c.getChunkIndex() == 0)
                    .findFirst()
                    .orElse(activeChunks.get(0));

            if (primaryChunk == null || !StringUtils.hasText(primaryChunk.getChunkText())) {
                continue;
            }

            Map<String, Object> metadata = new LinkedHashMap<>();
            String evidenceId = "E" + evidenceIndex;
            metadata.put("evidenceId", evidenceId);
            metadata.put("groupId", groupId);
            metadata.put("documentId", doc.getId());
            metadata.put("chunkId", primaryChunk.getId());
            metadata.put("chunkIndex", primaryChunk.getChunkIndex());
            metadata.put("fileName", doc.getFileName());
            metadata.put("score", 1.0D);
            metadata.put("retrievalSource", "GLOBAL");
            metadata.put("coverageMode", "GLOBAL_TRAVERSAL");

            String evidenceText = "文件名：" + doc.getFileName() + "\n" + primaryChunk.getChunkText().trim();

            documents.add(Document.builder()
                    .id(evidenceId)
                    .text(evidenceText)
                    .metadata(metadata)
                    .build());
            
            evidenceIndex++;
        }

        if (documents.isEmpty()) {
            return RetrievedEvidenceBundle.empty();
        }

        EvidenceLevel evidenceLevel = EvidenceLevel.SUFFICIENT;
        return new RetrievedEvidenceBundle(
                documents, 
                evidenceLevel, 
                "当前为全局遍历模式，已列出所有可用文档的概览。请根据这些文档分别总结回答，仍然不得超出提供的信息进行臆测。"
        );
    }

    /**
     * 选择最终进入上下文的候选切片。
     * <p>
     * 普通问答按相关性取前 topK；当用户要求“每个文档/所有文档”时，先给不同文档各保留一个最高分切片，
     * 避免单个高相关文档的多个切片挤掉其他文档。
     * </p>
     */
    private List<RetrievalCandidate> selectRankedCandidates(
            List<RetrievalCandidate> sortedCandidates,
            int topK,
            boolean preferDocumentCoverage) {
        if (!preferDocumentCoverage) {
            return sortedCandidates.stream().limit(topK).toList();
        }
        List<RetrievalCandidate> selectedCandidates = new ArrayList<>();
        Set<Long> selectedChunkIds = new LinkedHashSet<>();
        Set<Long> coveredDocumentIds = new LinkedHashSet<>();
        for (RetrievalCandidate candidate : sortedCandidates) {
            if (selectedCandidates.size() >= topK) {
                break;
            }
            if (coveredDocumentIds.add(candidate.documentId())) {
                selectedCandidates.add(candidate);
                selectedChunkIds.add(candidate.chunkId());
            }
        }
        for (RetrievalCandidate candidate : sortedCandidates) {
            if (selectedCandidates.size() >= topK) {
                break;
            }
            if (selectedChunkIds.add(candidate.chunkId())) {
                selectedCandidates.add(candidate);
            }
        }
        return selectedCandidates;
    }

    /** 判断问题是否更需要跨文档覆盖，而不是只追求最高相关切片。 */
    private boolean shouldPreferDocumentCoverage(String question) {
        String normalizedQuestion = question.toLowerCase(Locale.ROOT);
        return normalizedQuestion.contains("每个文档")
                || normalizedQuestion.contains("每份文档")
                || normalizedQuestion.contains("各个文档")
                || normalizedQuestion.contains("逐个文档")
                || normalizedQuestion.contains("按文档")
                || normalizedQuestion.contains("文档分别")
                || normalizedQuestion.contains("所有文档")
                || normalizedQuestion.contains("全部文档")
                || normalizedQuestion.contains("all documents")
                || normalizedQuestion.contains("each document")
                || normalizedQuestion.contains("every document")
                || normalizedQuestion.contains("per document")
                || normalizedQuestion.contains("document by document");
    }

    /**
     * 解析当前用户在该群组内可见的文档 ID 集合。
     * <p>
     * 身份来源按优先级取用：
     * <ol>
     *   <li>本进程 {@link UserContext}（JWT 已解析，含 systemRole，保真度最高）；</li>
     *   <li>调用方显式传入的 {@code callerUserId}（服务间调用且无法透传 JWT 时的兜底）。</li>
     * </ol>
     * 返回 {@code null} 表示不做文档级过滤，仅出现在两种场景：系统管理员，
     * 或两路身份都缺失的进程内后台任务。返回空集合表示该用户无任何被授权文档，
     * 检索应直接返回空证据。
     * </p>
     * <p>
     * <b>注意：</b>走 {@code callerUserId} 兜底时，即便该用户实际是系统管理员，
     * 也只会拿到「被显式授权的文档」——因为本服务不接受调用方声明的权限结论，
     * 只接受用户身份。这是有意的安全侧降级：宁可少给，不可越权。
     * </p>
     */
    private Set<Long> resolveVisibleDocumentIds(Long groupId, Long callerUserId) {
        if (knowledgeDocumentClient == null) {
            return null;
        }
        AuthenticatedUser currentUser = UserContext.get();
        if (currentUser != null && currentUser.userId() != null) {
            if (currentUser.systemRole() == SystemRole.ADMIN) {
                return null;
            }
            // knowledge 不可用时 Fallback 返回空集 —— 等价于「无可见文档」，检索直接返回空证据，
            // 这是安全侧降级：宁可查不到，也不放行越权内容。
            return knowledgeDocumentClient.getVisibleDocumentIds(groupId, currentUser.userId());
        }
        if (callerUserId != null && callerUserId > 0) {
            return knowledgeDocumentClient.getVisibleDocumentIds(groupId, callerUserId);
        }
        return null;
    }

    /** 合并向量检索结果到候选集合，累加 RRF 评分 */
    private void mergeVectorHits(Map<Long, RetrievalCandidate> candidates, Long groupId, String query) {

        List<VectorRetrievalAdapter.VectorHit> vectorHits = vectorRetrievalAdapter.search(groupId, query, CHANNEL_TOP_K);

        for (int index = 0; index < vectorHits.size(); index++) {
            VectorRetrievalAdapter.VectorHit hit = vectorHits.get(index);
            RetrievalCandidate candidate = candidates.computeIfAbsent(hit.chunkId(), ignored -> RetrievalCandidate.fromVectorHit(hit));
            candidate.mergeVectorHit(hit, index + 1);
        }
    }

    /** 合并关键词检索结果到候选集合，累加 RRF 评分 */
    private void mergeKeywordHits(Map<Long, RetrievalCandidate> candidates, Long groupId, String query) {

        List<ElasticsearchChunkIndexService.KeywordHit> keywordHits = elasticsearchChunkIndexService.search(groupId, query, CHANNEL_TOP_K);
        for (int index = 0; index < keywordHits.size(); index++) {

            ElasticsearchChunkIndexService.KeywordHit hit = keywordHits.get(index);
            RetrievalCandidate candidate = candidates.computeIfAbsent(hit.chunkId(), ignored -> RetrievalCandidate.fromKeywordHit(hit));
            candidate.mergeKeywordHit(hit, index + 1);
        }
    }

    /** 将数据库查询结果按 chunkId 索引，便于快速查找 */
    private Map<Long, Map<String, Object>> indexRows(List<Map<String, Object>> rows) {
        Map<Long, Map<String, Object>> rowByChunkId = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            rowByChunkId.put(requireLong(getValue(row, "chunkId"), "chunkId"), row);
        }
        return rowByChunkId;
    }

    /** 将检索候选和数据库数据组装为 Spring AI 的 Document 对象 */
    private Document toDocument(
            String evidenceId,
            Map<String, Object> row,
            RetrievalCluster cluster,
            Map<Long, List<DocumentChunkEntity>> chunkWindowCache,
            String coverageMode) {
        Long documentId = requireLong(getValue(row, "documentId"), "documentId");
        Integer chunkIndex = requireInteger(getValue(row, "chunkIndex"), "chunkIndex");
        if (!documentId.equals(cluster.documentId()) || !chunkIndex.equals(cluster.primaryChunkIndex())) {
            throw new BusinessException("检索结果与文档切片不一致");
        }
        Long chunkId = requireLong(getValue(row, "chunkId"), "chunkId");
        String fileName = requireText(getValue(row, "fileName"), "fileName");
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("evidenceId", evidenceId);
        metadata.put("groupId", requireLong(getValue(row, "groupId"), "groupId"));
        metadata.put("documentId", documentId);
        metadata.put("chunkId", chunkId);
        metadata.put("chunkIndex", chunkIndex);
        metadata.put("primaryChunkId", cluster.primaryChunkId());
        metadata.put("primaryChunkIndex", cluster.primaryChunkIndex());
        metadata.put("startChunkIndex", cluster.expandedStartChunkIndex(neighborWindow));
        metadata.put("endChunkIndex", cluster.expandedEndChunkIndex(neighborWindow));
        metadata.put("fileName", fileName);
        double normalizedScore = normalizeScore(cluster.rankingScore());
        metadata.put("score", normalizedScore);
        metadata.put("retrievalSource", cluster.source());
        metadata.put("coverageMode", coverageMode);
        metadata.put("vectorScore", cluster.vectorScore());
        metadata.put("keywordScore", cluster.keywordScore());
        metadata.put("hybridScore", cluster.rankingScore());
        String evidenceText = buildEvidenceWindow(row, cluster, chunkWindowCache);
        if (!StringUtils.hasText(evidenceText)) {
            return null;
        }
        return Document.builder()
                .id(evidenceId)
                .text(evidenceText)
                .metadata(metadata)
                .build();
    }

    /** 构建证据窗口文本：根据聚类的切片范围和邻居窗口拼接切片文本 */
    private String buildEvidenceWindow(
            Map<String, Object> row,
            RetrievalCluster cluster,
            Map<Long, List<DocumentChunkEntity>> chunkWindowCache) {
        Long groupId = requireLong(getValue(row, "groupId"), "groupId");
        Long documentId = requireLong(getValue(row, "documentId"), "documentId");
        String fileName = requireText(getValue(row, "fileName"), "fileName");
        List<DocumentChunkEntity> chunks = chunkWindowCache.computeIfAbsent(
                documentId,
                ignored -> {
                    List<DocumentChunkEntity> window =
                            ingestionChunkClient.selectReadyActiveChunksByDocumentId(groupId, documentId);
                    return window == null ? List.<DocumentChunkEntity>of() : window;
                });
        if (chunks.isEmpty()) {
            return null;
        }
        int startIndex = cluster.expandedStartChunkIndex(neighborWindow);
        int endIndex = cluster.expandedEndChunkIndex(neighborWindow);
        StringBuilder builder = new StringBuilder();
        for (DocumentChunkEntity chunk : chunks) {
            if (chunk.getChunkIndex() != null
                    && chunk.getChunkIndex() >= startIndex
                    && chunk.getChunkIndex() <= endIndex
                    && StringUtils.hasText(chunk.getChunkText())) {
                if (!builder.isEmpty()) {
                    builder.append("\n");
                }
                builder.append(chunk.getChunkText().trim());
            }
        }
        if (builder.isEmpty()) {
            return null;
        }
        return "文件名：" + fileName + "\n" + builder;
    }

    /** 将候选切片聚合为类簇：同一文档中连续的切片合并为一个类簇 */
    private List<RetrievalCluster> buildClusters(List<RetrievalCandidate> rankedCandidates) {
        Map<Long, List<RetrievalCandidate>> candidatesByDocumentId = new LinkedHashMap<>();
        for (RetrievalCandidate candidate : rankedCandidates) {
            candidatesByDocumentId.computeIfAbsent(candidate.documentId(), ignored -> new ArrayList<>()).add(candidate);
        }
        List<RetrievalCluster> clusters = new ArrayList<>();
        for (List<RetrievalCandidate> sameDocumentCandidates : candidatesByDocumentId.values()) {
            List<RetrievalCandidate> sortedByChunkIndex = sameDocumentCandidates.stream()
                    .sorted(Comparator.comparing(RetrievalCandidate::chunkIndex))
                    .toList();
            RetrievalCluster currentCluster = null;
            for (RetrievalCandidate candidate : sortedByChunkIndex) {
                if (currentCluster == null || !currentCluster.isContinuousWith(candidate)) {
                    currentCluster = new RetrievalCluster(candidate);
                    clusters.add(currentCluster);
                    continue;
                }
                currentCluster.add(candidate);
            }
        }
        return clusters.stream()
                .sorted(Comparator
                        .comparingDouble(RetrievalCluster::rankingScore).reversed()
                        .thenComparing(RetrievalCluster::primaryChunkId))
                .toList();
    }

    /** 评估检索结果的证据充分度等级 */
    private EvidenceLevel evaluateEvidenceLevel(List<Document> documents) {
        if (documents.isEmpty()) {
            return EvidenceLevel.NONE;
        }
        boolean hasBothSource = documents.stream()
                .map(document -> document.getMetadata().get("retrievalSource"))
                .anyMatch("BOTH"::equals);
        boolean hasVectorEvidence = documents.stream()
                .map(document -> document.getMetadata().get("retrievalSource"))
                .anyMatch(source -> "VECTOR".equals(source) || "BOTH".equals(source));
        double topScore = documents.stream()
                .map(document -> document.getMetadata().get("score"))
                .filter(Double.class::isInstance)
                .map(Double.class::cast)
                .max(Double::compareTo)
                .orElse(0D);
        // 归一化后 score ≥ 0.85 对应双通道 rank-1 或多次高排名命中
        if (documents.size() >= 2 && (hasBothSource || (hasVectorEvidence && topScore >= 0.85D))) {
            return EvidenceLevel.SUFFICIENT;
        }
        if (hasBothSource || documents.size() >= 2) {
            return EvidenceLevel.PARTIAL;
        }
        return EvidenceLevel.WEAK;
    }

    /** 根据证据等级生成对应的回答指导语 */
    private String buildEvidenceGuidance(EvidenceLevel evidenceLevel) {
        return switch (evidenceLevel) {
            case NONE -> "当前没有可用证据，必须直接拒答。";
            case WEAK -> "当前证据相关性有限，只能谨慎回答，必须明确说明依据有限，不能给出确定性结论。";
            case PARTIAL -> "当前证据只覆盖部分问题，只能回答证据明确支持的部分，未覆盖部分必须明确说明不足。";
            case SUFFICIENT -> "当前证据较充分，可以正常回答，但仍然不得超出证据进行臆测。";
        };
    }

    /**
     * 将原始 RRF 融合评分归一化到 [0, 1] 区间。
     * <p>
     * 使用指数饱和函数 {@code 1 - e^(-x)}，具有以下特性：
     * <ul>
     * <li>边际递减：每增加一份独立证据，分数增幅逐渐变小，符合证据积累直觉</li>
     * <li>自动适配：无需硬编码除数，不受查询条数和 topK 变化影响</li>
     * <li>渐进逼近 1：体现检索系统固有的不确定性</li>
     * </ul>
     * <p>
     * 典型映射（k=0 时）：
     * <ul>
     * <li>单通道 rank-1 命中（原始分 1.0） → 0.63</li>
     * <li>双通道 rank-1 命中（原始分 2.0） → 0.86</li>
     * <li>多查询多次命中（原始分 ≥ 3.0） → ≥ 0.95</li>
     * </ul>
     *
     * @param rawRrfScore 原始 RRF 累加评分（k=0 时值域 [0, +∞)）
     * @return 归一化到 [0, 1) 的评分
     */
    private double normalizeScore(double rawRrfScore) {
        return 1.0 - Math.exp(-rawRrfScore);
    }

    /** 从 Row Map 中获取值，支持驼峰和小写两种键名 */
    private Object getValue(Map<String, Object> row, String field) {
        Object value = row.get(field);
        if (value != null) {
            return value;
        }
        return row.get(field.toLowerCase());
    }

    /** 校验 groupId 为正数 */
    private Long requirePositiveGroupId(Long groupId) {
        if (groupId == null || groupId <= 0) {
            throw new BusinessException("groupId 非法");
        }
        return groupId;
    }

    /** 校验问题非空并 trim */
    private String requireQuestion(String question) {
        if (!StringUtils.hasText(question)) {
            throw new BusinessException("问题不能为空");
        }
        return question.trim();
    }

    /** 安全转换为 Long，失败时抛出业务异常 */
    private Long requireLong(Object value, String field) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        throw new BusinessException("检索结果缺少字段: " + field);
    }

    /** 安全转换为 Integer，失败时抛出业务异常 */
    private Integer requireInteger(Object value, String field) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        throw new BusinessException("检索结果缺少字段: " + field);
    }

    /** 安全转换为非空字符串，失败时抛出业务异常 */
    private String requireText(Object value, String field) {
        if (value instanceof String text && StringUtils.hasText(text)) {
            return text.trim();
        }
        throw new BusinessException("检索结果缺少字段: " + field);
    }

    /**
     * 检索候选项，代表一个切片在检索结果中的命中信息。
     * <p>
     * 记录该切片在向量检索和关键词检索中的命中情况、各通道评分和 RRF 融合评分。
     * </p>
     */
    static final class RetrievalCandidate {

        /** 所属文档 ID */
        private final Long documentId;
        /** 切片 ID */
        private final Long chunkId;
        /** 切片在文档中的序号 */
        private final Integer chunkIndex;
        /** 切片文本（供 reranker 精排使用） */
        private final String text;
        /** 向量检索评分（取多次命中的最大值） */
        private double vectorScore;
        /** 关键词检索评分（取多次命中的最大值） */
        private double keywordScore;
        /** RRF 融合评分（累加值） */
        private double rankingScore;
        /** 是否在向量检索中命中 */
        private boolean vectorMatched;
        /** 是否在关键词检索中命中 */
        private boolean keywordMatched;

        private RetrievalCandidate(Long documentId, Long chunkId, Integer chunkIndex, String text) {
            this.documentId = documentId;
            this.chunkId = chunkId;
            this.chunkIndex = chunkIndex;
            this.text = text;
        }

        /** 从向量检索命中结果创建候选项 */
        static RetrievalCandidate fromVectorHit(VectorRetrievalAdapter.VectorHit hit) {
            return new RetrievalCandidate(hit.documentId(), hit.chunkId(), hit.chunkIndex(), hit.chunkText());
        }

        /** 从关键词检索命中结果创建候选项 */
        static RetrievalCandidate fromKeywordHit(ElasticsearchChunkIndexService.KeywordHit hit) {
            return new RetrievalCandidate(hit.documentId(), hit.chunkId(), hit.chunkIndex(), hit.chunkText());
        }

        /** 合并向量检索命中：更新评分并累加 RRF 分数 */
        void mergeVectorHit(VectorRetrievalAdapter.VectorHit hit, int rank) {
            this.vectorMatched = true;
            this.vectorScore = Math.max(this.vectorScore, hit.score());
            this.rankingScore += reciprocalRank(rank);
        }

        /** 合并关键词检索命中：更新评分并累加 RRF 分数 */
        void mergeKeywordHit(ElasticsearchChunkIndexService.KeywordHit hit, int rank) {
            this.keywordMatched = true;
            this.keywordScore = Math.max(this.keywordScore, hit.normalizedScore());
            this.rankingScore += reciprocalRank(rank);
        }

        Long documentId() {
            return documentId;
        }

        Long chunkId() {
            return chunkId;
        }

        Integer chunkIndex() {
            return chunkIndex;
        }

        String text() {
            return text;
        }

        double vectorScore() {
            return vectorScore;
        }

        double keywordScore() {
            return keywordScore;
        }

        double rankingScore() {
            return rankingScore;
        }

        /** 获取检索来源：BOTH（双通道）、VECTOR 或 KEYWORD */
        String source() {
            if (vectorMatched && keywordMatched) {
                return "BOTH";
            }
            return vectorMatched ? "VECTOR" : "KEYWORD";
        }

        /** 计算 RRF 倒数排名分数：1 / (k + rank) */
        private double reciprocalRank(int rank) {
            return 1D / (RRF_K + Math.max(rank, 1));
        }
    }

    /**
     * 检索类簇，代表同一文档中连续切片的聚合组。
     * <p>
     * 将连续的切片合并为一个证据单元，跟踪主要候选项（评分最高者）和切片范围。
     * </p>
     */
    static final class RetrievalCluster {

        /** 所属文档 ID */
        private final Long documentId;
        /** 类簇内的所有候选切片 */
        private final List<RetrievalCandidate> members = new ArrayList<>();
        /** 主要候选项（评分最高的切片） */
        private RetrievalCandidate primaryCandidate;
        /** 类簇的起始切片序号 */
        private int startChunkIndex;
        /** 类簇的结束切片序号 */
        private int endChunkIndex;
        /** 类簇的 RRF 融合评分（取成员最大值） */
        private double rankingScore;
        /** 类簇的向量检索评分（取成员最大值） */
        private double vectorScore;
        /** 类簇的关键词检索评分（取成员最大值） */
        private double keywordScore;
        /** 类簇是否包含向量检索命中的成员 */
        private boolean hasVectorSource;
        /** 类簇是否包含关键词检索命中的成员 */
        private boolean hasKeywordSource;

        private RetrievalCluster(RetrievalCandidate seed) {
            this.documentId = seed.documentId();
            this.startChunkIndex = seed.chunkIndex();
            this.endChunkIndex = seed.chunkIndex();
            add(seed);
        }

        /** 判断候选切片是否与当前类簇连续（同文档且序号相邻） */
        boolean isContinuousWith(RetrievalCandidate candidate) {
            return documentId.equals(candidate.documentId()) && candidate.chunkIndex() == endChunkIndex + 1;
        }

        /** 添加候选切片到类簇，更新范围、评分和主要候选项 */
        void add(RetrievalCandidate candidate) {
            members.add(candidate);
            endChunkIndex = Math.max(endChunkIndex, candidate.chunkIndex());
            startChunkIndex = Math.min(startChunkIndex, candidate.chunkIndex());
            rankingScore = Math.max(rankingScore, candidate.rankingScore());
            vectorScore = Math.max(vectorScore, candidate.vectorScore());
            keywordScore = Math.max(keywordScore, candidate.keywordScore());
            hasVectorSource = hasVectorSource || "VECTOR".equals(candidate.source())
                    || "BOTH".equals(candidate.source());
            hasKeywordSource = hasKeywordSource || "KEYWORD".equals(candidate.source())
                    || "BOTH".equals(candidate.source());
            if (primaryCandidate == null
                    || candidate.rankingScore() > primaryCandidate.rankingScore()
                    || (candidate.rankingScore() == primaryCandidate.rankingScore()
                            && candidate.chunkIndex() < primaryCandidate.chunkIndex())) {
                primaryCandidate = candidate;
            }
        }

        Long documentId() {
            return documentId;
        }

        Long primaryChunkId() {
            return primaryCandidate.chunkId();
        }

        Integer primaryChunkIndex() {
            return primaryCandidate.chunkIndex();
        }

        double rankingScore() {
            return rankingScore;
        }

        double vectorScore() {
            return vectorScore;
        }

        double keywordScore() {
            return keywordScore;
        }

        /** 获取扩展后的起始切片序号（向前扩展 neighborWindow 个切片，最小为 0） */
        int expandedStartChunkIndex(int neighborWindow) {
            return Math.max(0, startChunkIndex - Math.max(0, neighborWindow));
        }

        /** 获取扩展后的结束切片序号（向后扩展 neighborWindow 个切片） */
        int expandedEndChunkIndex(int neighborWindow) {
            return endChunkIndex + Math.max(0, neighborWindow);
        }

        /** 获取类簇的检索来源：BOTH（双通道）、VECTOR 或 KEYWORD */
        String source() {
            if (hasVectorSource && hasKeywordSource) {
                return "BOTH";
            }
            return hasVectorSource ? "VECTOR" : "KEYWORD";
        }
    }
}
