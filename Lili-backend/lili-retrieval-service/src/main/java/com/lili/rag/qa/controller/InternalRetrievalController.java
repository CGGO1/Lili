package com.lili.rag.qa.controller;

import com.lili.rag.api.client.RetrievalClient;
import com.lili.rag.api.dto.EvidenceBundleDTO;
import com.lili.rag.api.dto.EvidenceDocumentDTO;
import com.lili.rag.api.dto.RetrievalRequestDTO;
import com.lili.rag.qa.model.EvidenceLevel;
import com.lili.rag.qa.rag.HybridChunkRetrievalService;
import com.lili.rag.qa.rag.RetrievedEvidenceBundle;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link RetrievalClient} 的服务端实现：整个 RAG 取证链路的唯一入口。
 *
 * <h3>为什么证据要转成 DTO 才回传</h3>
 * <p>
 * 检索内部用 Spring AI 的 {@link Document} 承载证据，它带 embedding、media 等字段，
 * 直接序列化既臃肿又会把 qa-service 绑死在同一个 Spring AI 版本上。
 * 服务边界统一收敛为 {@link EvidenceDocumentDTO}，只传 id / text / metadata / score
 * 四个要素，由 qa 侧的 {@code ReadyChunkDocumentRetriever} 还原成本进程的 Document。
 * </p>
 *
 * <h3>身份与权限</h3>
 * <p>
 * 请求体里的 {@code userId} 只是「身份声明」，不是「权限结论」——
 * 文档级可见性一律由本服务回调 knowledge-service 重新计算。
 * qa 在 SSE 推流线程里发起检索时 JWT 无法透传，这个字段是唯一的身份来源，
 * 缺了它就会退化成不过滤，因此不允许调用方省略。
 * </p>
 */
@Slf4j
@RestController
@RequestMapping("/internal/retrieval")
public class InternalRetrievalController implements RetrievalClient {

    /** 默认证据条数，与 qa 侧 retriever 的默认值保持一致 */
    private static final int DEFAULT_TOP_K = 5;
    /** 单次请求允许的最大证据条数，防止调用方传入超大 topK 撑爆上下文 */
    private static final int MAX_TOP_K = 30;

    private final HybridChunkRetrievalService hybridChunkRetrievalService;

    public InternalRetrievalController(HybridChunkRetrievalService hybridChunkRetrievalService) {
        this.hybridChunkRetrievalService = hybridChunkRetrievalService;
    }

    /**
     * 执行一次完整混合检索。
     * <p>
     * 参数非法或问题为空时返回 {@link EvidenceBundleDTO#empty()} 而非抛异常：
     * 对 RAG 链路而言「拒答」是可用的结果，让 qa 侧因 500 而中断整轮对话反而更糟。
     * </p>
     */
    @Override
    public EvidenceBundleDTO retrieve(RetrievalRequestDTO request) {
        if (request == null || request.getGroupId() == null || request.getGroupId() <= 0
                || !StringUtils.hasText(request.getQuestion())) {
            log.warn("忽略非法的检索请求: {}", request);
            return EvidenceBundleDTO.empty();
        }
        int topK = resolveTopK(request.getTopK());
        RetrievedEvidenceBundle bundle = hybridChunkRetrievalService.retrieve(
                request.getGroupId(), request.getQuestion(), topK, request.getUserId());
        return toDto(bundle);
    }

    /** topK 归一化：非正值取默认，超过上限则夹到上限 */
    private int resolveTopK(Integer topK) {
        if (topK == null || topK <= 0) {
            return DEFAULT_TOP_K;
        }
        return Math.min(topK, MAX_TOP_K);
    }

    /** 进程内证据束 -> 传输态证据束 */
    private EvidenceBundleDTO toDto(RetrievedEvidenceBundle bundle) {
        if (bundle == null || bundle.documents() == null || bundle.documents().isEmpty()) {
            return EvidenceBundleDTO.empty();
        }
        List<EvidenceDocumentDTO> documents = new ArrayList<>(bundle.documents().size());
        for (Document document : bundle.documents()) {
            if (document == null || !StringUtils.hasText(document.getText())) {
                continue;
            }
            documents.add(toDocumentDto(document));
        }
        if (documents.isEmpty()) {
            return EvidenceBundleDTO.empty();
        }
        EvidenceLevel level = bundle.evidenceLevel() == null ? EvidenceLevel.NONE : bundle.evidenceLevel();
        return new EvidenceBundleDTO(documents, level, bundle.evidenceGuidance());
    }

    /** 单条证据 Document -> DTO；score 从 metadata 中提取，保证跨进程后排序信息不丢 */
    private EvidenceDocumentDTO toDocumentDto(Document document) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (document.getMetadata() != null) {
            metadata.putAll(document.getMetadata());
        }
        return new EvidenceDocumentDTO(
                document.getId(),
                document.getText(),
                metadata,
                extractScore(metadata.get("score"))
        );
    }

    /** metadata 中的 score 可能是 Double / Float / String，统一归一为 Double */
    private Double extractScore(Object score) {
        if (score instanceof Number number) {
            return number.doubleValue();
        }
        if (score instanceof String text && StringUtils.hasText(text)) {
            try {
                return Double.valueOf(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
