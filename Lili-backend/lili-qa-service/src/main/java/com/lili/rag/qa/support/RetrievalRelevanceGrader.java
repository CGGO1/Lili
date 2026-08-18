package com.lili.rag.qa.support;

import com.lili.rag.qa.rag.RetrievedEvidenceBundle;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 检索侧领域相关性评分器（Corrective RAG 思路）。
 * <p>
 * 在问答编排「检索之后、生成之前」对召回证据做相关性复核：
 * 仅对<b>服装外贸领域</b>问题启用（{@link DomainRouter} 路由，通用问题直接跳过不误伤），
 * 调用大模型对每条证据标注是否与问题相关；剔除明确不相关的噪声切片，
 * 降低幻觉与答非所问风险。相关性不足时不会返回空证据（至少保留 1 条），避免误拒答。
 * </p>
 * <p>
 * 失败兜底：组件关闭、非领域问题、或模型调用异常时，原样返回检索结果，绝不阻断主流程。
 * </p>
 */
@Service
public class RetrievalRelevanceGrader {

    private static final Logger log = LoggerFactory.getLogger(RetrievalRelevanceGrader.class);

    /** 相关性不足时仍至少保留的证据条数，避免误判导致无证据可答 */
    private static final int MIN_KEEP = 1;
    /** 单次评分最多处理的证据条数（超出部分直接视为相关保留） */
    private static final int MAX_GRADE = 12;

    private final ChatClient graderClient;
    private final DomainRouter domainRouter;
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    public RetrievalRelevanceGrader(
            @Qualifier("qaGraderChatClient") ChatClient graderClient,
            DomainRouter domainRouter,
            ObjectMapper objectMapper,
            @Value("${lili.qa.crag.enabled:true}") boolean enabled) {
        this.graderClient = graderClient;
        this.domainRouter = domainRouter;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
    }

    /**
     * 对检索证据做领域相关性复核并剔除噪声。
     *
     * @return 复核后的证据束（关闭 / 非领域 / 失败时原样返回）
     */
    public RetrievedEvidenceBundle grade(String question, RetrievedEvidenceBundle bundle) {
        if (!enabled || bundle == null) {
            return bundle;
        }
        if (!domainRouter.isApparelTradeDomain(question)) {
            return bundle;
        }
        List<Document> docs = bundle.documents();
        if (docs == null || docs.size() <= MIN_KEEP) {
            return bundle;
        }
        try {
            List<Integer> relevant = callGrader(question, docs);
            if (relevant == null || relevant.isEmpty()) {
                return bundle; // 一条都没判相关 → 保守保留全部，不误拒
            }
            Set<Integer> keep = new HashSet<>(relevant);
            List<Document> filtered = new ArrayList<>();
            for (int i = 0; i < docs.size(); i++) {
                if (keep.contains(i)) {
                    filtered.add(docs.get(i));
                }
            }
            if (filtered.size() < MIN_KEEP) {
                return bundle;
            }
            log.info("CRAG 相关性复核: 原始 {} 条 -> 保留相关 {} 条", docs.size(), filtered.size());
            return new RetrievedEvidenceBundle(filtered, bundle.evidenceLevel(), bundle.evidenceGuidance());
        } catch (Exception e) {
            log.warn("CRAG 相关性评分失败，降级使用原始证据", e);
            return bundle;
        }
    }

    private List<Integer> callGrader(String question, List<Document> docs) {
        int n = Math.min(docs.size(), MAX_GRADE);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            String text = docs.get(i).getText();
            if (text != null && text.length() > 400) {
                text = text.substring(0, 400);
            }
            sb.append("[").append(i).append("] ").append(text == null ? "" : text).append("\n\n");
        }
        String system = "你是检索质量评审。只依据给定证据与问题的主题相关性判断，不引入外部知识。"
                + "输出严格 JSON：{\"relevant\":[相关证据的序号列表]}。与问题主题无关或明显噪声的切片不要列入。";
        String user = "【问题】\n" + question + "\n\n【候选证据】\n" + sb
                + "\n请输出相关证据的序号（0 起）。";
        String content = graderClient.prompt()
                .system(system)
                .user(user)
                .options(OpenAiChatOptions.builder().temperature(0.0)
                        .extraBody(Map.of("thinking", Map.of("type", "disabled"))).build())
                .call()
                .content();
        if (!StringUtils.hasText(content)) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(content);
            JsonNode arr = root.get("relevant");
            List<Integer> list = new ArrayList<>();
            if (arr != null && arr.isArray()) {
                for (JsonNode node : arr) {
                    if (node.isInt() && node.intValue() < n) {
                        list.add(node.intValue());
                    }
                }
            }
            return list;
        } catch (Exception e) {
            log.warn("CRAG 评分结果解析失败: {}", e.getMessage());
            return null;
        }
    }
}
