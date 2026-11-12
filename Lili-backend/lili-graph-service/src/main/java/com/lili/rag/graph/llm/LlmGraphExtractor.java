package com.lili.rag.graph.llm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 基于智谱 GLM 的 LLM 图谱抽取器。
 * <p>
 * 读取文档全文，让大模型抽取「实体 + 关系」并以 JSON 返回，再交给
 * {@code GraphServiceImpl} 落库到 Neo4j（按 groupId + documentId/fileName 隔离）。
 * 配置项见 {@code lili.graph.llm.*}，API Key 复用 {@code ZHIPU_API_KEY} 环境变量。
 * </p>
 */
@Component
public class LlmGraphExtractor {

    private static final Logger log = LoggerFactory.getLogger(LlmGraphExtractor.class);

    private static final String SYSTEM_PROMPT =
            "你是一个知识图谱抽取助手，擅长从中文或英文文档中抽取关键实体以及实体之间的关系。";

    private static final Pattern CODE_FENCE = Pattern.compile("(?s)```(?:json)?\\s*(.*?)```");

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    private final boolean enabled;
    private final String baseUrl;
    private final String apiKey;
    private final String model;

    public LlmGraphExtractor(
            RestTemplateBuilder builder,
            ObjectMapper objectMapper,
            @Value("${lili.graph.llm.enabled:true}") boolean enabled,
            @Value("${lili.graph.llm.base-url:https://open.bigmodel.cn/api/paas}") String baseUrl,
            @Value("${lili.graph.llm.api-key:${ZHIPU_API_KEY:}}") String apiKey,
            @Value("${lili.graph.llm.model:glm-4.7-flash}") String model) {
        // LLM 抽取大文档可能耗时 10~60s，读取超时放宽到 2 分钟，连接超时保持 10s
        this.restTemplate = builder
                .setConnectTimeout(Duration.ofSeconds(10))
                .setReadTimeout(Duration.ofSeconds(120))
                .build();
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
    }

    /** 是否可用：开关开启且已配置 API Key */
    public boolean available() {
        return enabled && apiKey != null && !apiKey.isBlank();
    }

    /**
     * 对给定文本做 LLM 实体/关系抽取。
     *
     * @param text 文档全文（调用方负责截断到模型上下文上限）
     * @return 抽取结果（实体 + 关系）
     * @throws IllegalStateException 调用或解析失败时抛出
     */
    public LlmResult extract(String text) {
        if (text == null || text.isBlank()) {
            return new LlmResult(List.of(), List.of());
        }
        String prompt = buildPrompt(text);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(apiKey);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("temperature", 0.2);
        body.put("messages", List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", prompt)
        ));

        HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);
        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl + "/v4/chat/completions", request, String.class);
        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
            throw new IllegalStateException("智谱 GLM 调用失败: HTTP " + response.getStatusCode());
        }
        return parse(response.getBody());
    }

    private String buildPrompt(String text) {
        return "请阅读以下文档内容，抽取其中的关键实体以及实体之间的关系，仅输出 JSON。\n"
                + "JSON 结构：\n"
                + "{\"entities\":[{\"name\":\"实体名\",\"type\":\"人物|机构|地点|产品|事件|时间|概念\"}],"
                + "\"relations\":[{\"source\":\"实体名\",\"target\":\"实体名\",\"type\":\"关系描述\"}]}\n"
                + "要求：\n"
                + "- entities 为去重后的关键实体，type 从给定枚举中选最贴切的一个；\n"
                + "- relations 描述 source 到 target 的有向关系，type 用简短中文描述（如“任职于”“位于”“推出”“合作”）；\n"
                + "- 只输出 JSON，不要包含任何解释或 Markdown 代码块标记。\n\n"
                + "文档内容：\n" + text;
    }

    private LlmResult parse(String bodyJson) {
        try {
            JsonNode root = objectMapper.readTree(bodyJson);
            JsonNode choices = root.get("choices");
            if (choices == null || !choices.isArray() || choices.isEmpty()) {
                throw new IllegalStateException("返回缺少 choices 数组");
            }
            JsonNode content = choices.get(0).path("message").path("content");
            if (content.isMissingNode() || content.asText().isBlank()) {
                throw new IllegalStateException("返回缺少 message.content");
            }
            String raw = stripFences(content.asText());
            JsonNode data = objectMapper.readTree(raw);

            List<LlmEntity> entities = new ArrayList<>();
            JsonNode entArr = data.get("entities");
            if (entArr != null && entArr.isArray()) {
                for (JsonNode n : entArr) {
                    String name = n.path("name").asText("").trim();
                    String type = n.path("type").asText("").trim();
                    if (!name.isEmpty()) {
                        entities.add(new LlmEntity(name, type));
                    }
                }
            }

            List<LlmRelation> relations = new ArrayList<>();
            JsonNode relArr = data.get("relations");
            if (relArr != null && relArr.isArray()) {
                for (JsonNode n : relArr) {
                    String source = n.path("source").asText("").trim();
                    String target = n.path("target").asText("").trim();
                    String type = n.path("type").asText("").trim();
                    if (!source.isEmpty() && !target.isEmpty()) {
                        relations.add(new LlmRelation(source, target, type));
                    }
                }
            }
            return new LlmResult(entities, relations);
        } catch (Exception e) {
            throw new IllegalStateException("解析智谱 GLM 返回失败: " + e.getMessage(), e);
        }
    }

    private String stripFences(String s) {
        Matcher m = CODE_FENCE.matcher(s.trim());
        if (m.find()) {
            return m.group(1).trim();
        }
        return s.trim();
    }

    // ─────────────────────────────────────────────
    // 返回结构
    // ─────────────────────────────────────────────

    /** 单次抽取结果 */
    public static class LlmResult {
        public List<LlmEntity> entities;
        public List<LlmRelation> relations;

        public LlmResult(List<LlmEntity> entities, List<LlmRelation> relations) {
            this.entities = entities;
            this.relations = relations;
        }
    }

    /** 实体 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LlmEntity {
        public String name;
        public String type;

        public LlmEntity(String name, String type) {
            this.name = name;
            this.type = type;
        }
    }

    /** 关系 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LlmRelation {
        public String source;
        public String target;
        public String type;

        public LlmRelation(String source, String target, String type) {
            this.source = source;
            this.target = target;
            this.type = type;
        }
    }
}
