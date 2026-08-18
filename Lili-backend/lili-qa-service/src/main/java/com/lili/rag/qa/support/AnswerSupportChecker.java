package com.lili.rag.qa.support;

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
import java.util.List;
import java.util.Map;

/**
 * 答案支撑自检（Self-RAG 思路）。
 * <p>
 * 在答案生成之后，校验回答中的关键陈述是否能被检索证据支撑。
 * 仅对<b>服装外贸领域</b>问题启用（{@link DomainRouter} 路由），通用问题跳过不误伤。
 * 当检测到未被证据支撑的陈述且开启兜底提示时，在答案末尾追加一句谨慎声明，
 * 提示用户以实际业务资料为准，避免把未核实内容当成定论。
 * </p>
 * <p>
 * 失败兜底：组件关闭、非领域问题、或模型调用异常时，一律判定为「已支撑」，绝不阻断或误改答案。
 * </p>
 */
@Service
public class AnswerSupportChecker {

    private static final Logger log = LoggerFactory.getLogger(AnswerSupportChecker.class);
    private static final int MAX_EVIDENCE = 8;
    private static final int MAX_EVIDENCE_LEN = 500;

    private final ChatClient graderClient;
    private final DomainRouter domainRouter;
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final boolean caveatEnabled;

    public AnswerSupportChecker(
            @Qualifier("qaGraderChatClient") ChatClient graderClient,
            DomainRouter domainRouter,
            ObjectMapper objectMapper,
            @Value("${lili.qa.selfrag.enabled:true}") boolean enabled,
            @Value("${lili.qa.selfrag.caveat.enabled:true}") boolean caveatEnabled) {
        this.graderClient = graderClient;
        this.domainRouter = domainRouter;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.caveatEnabled = caveatEnabled;
    }

    /**
     * 自检结果。
     *
     * @param supported         答案整体是否被证据支撑
     * @param shouldCaveat      是否应在答案末尾追加谨慎声明
     * @param caveatText        谨慎声明文本（shouldCaveat 为 true 时非空）
     * @param unsupportedClaims 未被支撑的具体陈述
     */
    public record SupportResult(boolean supported, boolean shouldCaveat, String caveatText,
                                List<String> unsupportedClaims) {
        public static final SupportResult PASS = new SupportResult(true, false, "", List.of());
    }

    /**
     * 校验答案是否被证据支撑。
     *
     * @return 已支撑 / 未支撑 / 需追加声明的结果（关闭、非领域、失败时返回 PASS）
     */
    public SupportResult check(String question, String answer, List<Document> documents) {
        if (!enabled) {
            return SupportResult.PASS;
        }
        if (!domainRouter.isApparelTradeDomain(question)) {
            return SupportResult.PASS;
        }
        if (!StringUtils.hasText(answer)) {
            return SupportResult.PASS;
        }
        try {
            List<String> unsupported = callChecker(question, answer, documents);
            if (unsupported == null) {
                return SupportResult.PASS; // 解析失败 → 保守判定已支撑
            }
            if (unsupported.isEmpty()) {
                return SupportResult.PASS;
            }
            if (!caveatEnabled) {
                return new SupportResult(false, false, "", unsupported);
            }
            String caveat = buildCaveat(unsupported);
            log.warn("Self-RAG 检测到答案存在未被证据直接支撑的陈述: {}", unsupported);
            return new SupportResult(false, true, caveat, unsupported);
        } catch (Exception e) {
            log.warn("Self-RAG 自检失败，降级判定为已支撑", e);
            return SupportResult.PASS;
        }
    }

    private List<String> callChecker(String question, String answer, List<Document> documents) {
        StringBuilder sb = new StringBuilder();
        int n = Math.min(documents == null ? 0 : documents.size(), MAX_EVIDENCE);
        for (int i = 0; i < n; i++) {
            String text = documents.get(i).getText();
            if (text != null && text.length() > MAX_EVIDENCE_LEN) {
                text = text.substring(0, MAX_EVIDENCE_LEN);
            }
            sb.append("[").append(i).append("] ").append(text == null ? "" : text).append("\n\n");
        }
        String system = "你是答案事实核查员。只依据给定证据判断回答中的陈述是否可被证据支撑，不引入外部知识。"
                + "把回答拆成关键事实陈述，逐条判断是否可由证据支撑。输出严格 JSON："
                + "{\"unsupported\":[未被证据支撑的具体陈述列表]}。若全部可支撑则为空列表。";
        String user = "【问题】\n" + question + "\n\n【回答】\n" + answer + "\n\n"
                + "【证据】\n" + (sb.length() == 0 ? "（无证据）" : sb) + "\n\n请输出未被支撑的陈述。";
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
            JsonNode arr = root.get("unsupported");
            List<String> list = new ArrayList<>();
            if (arr != null && arr.isArray()) {
                for (JsonNode node : arr) {
                    if (node.isTextual() && StringUtils.hasText(node.asText())) {
                        list.add(node.asText());
                    }
                }
            }
            return list;
        } catch (Exception e) {
            log.warn("Self-RAG 自检结果解析失败: {}", e.getMessage());
            return null;
        }
    }

    private String buildCaveat(List<String> unsupported) {
        return "\n\n（温馨提示：以上回答中部分内容未能在检索到的资料中直接核实，"
                + "涉及 HS 编码、税率、退税率、交期、单价等具体数值请以实际业务单据与官方最新规定为准。）";
    }
}
