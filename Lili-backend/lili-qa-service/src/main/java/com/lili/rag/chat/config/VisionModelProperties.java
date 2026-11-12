package com.lili.rag.chat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 视觉（多模态）模型连接配置，前缀 {@code lili.chat.vision}。
 * <p>
 * 用于接入智谱开放平台的免费视觉模型 GLM-4.6V-Flash（OpenAI 兼容协议）。
 * 独立于主对话模型，拥有自己的 completions path（共用同一把 ZHIPU_API_KEY）。
 * </p>
 */
@ConfigurationProperties(prefix = "lili.chat.vision")
@Data
public class VisionModelProperties {

    /** 智谱开放平台 API Key */
    private String apiKey = "";

    /** 智谱 OpenAI 兼容 base url（不含 /chat/completions） */
    private String baseUrl = "https://open.bigmodel.cn/api/paas/v4";

    /** 补全路径，与 baseUrl 拼接为完整请求地址 */
    private String completionsPath = "/chat/completions";

    /** 视觉模型 ID，须与智谱控制台免费额度页模型名一致 */
    private String model = "glm-4.6v-flash";

    /**
     * 限流(429)时单次请求的重试总时长（毫秒）。
     * 在窗口内不限次数重试（退避 + 轮换候选模型），直到成功或超时。
     */
    private long retryTimeoutMs = 180_000L;

    /** 两次限流重试之间的基础间隔（毫秒） */
    private long retryBackoffMs = 2_000L;
}
