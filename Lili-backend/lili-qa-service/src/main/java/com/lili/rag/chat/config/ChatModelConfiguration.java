package com.lili.rag.chat.config;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.model.SimpleApiKey;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatProperties;
import org.springframework.ai.model.openai.autoconfigure.OpenAiConnectionProperties;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.List;

/**
 * 对话模型 Bean 配置。
 * <p>
 * 系统只接入智谱开放平台的免费模型，两个 OpenAI 兼容端点：
 * <ul>
 *   <li>{@code openAiChatModel}：主对话模型 GLM-4.7-Flash（免费文本），{@code @Primary}，由
 *       {@code spring.ai.openai.*} 配置驱动；由于要新增第二个 {@link OpenAiChatModel} Bean，
 *       已显式排除自动配置以避免注入歧义。</li>
 *   <li>{@code glmVisionChatModel}：智谱免费视觉模型 GLM-4.6V-Flash，由
 *       {@code lili.chat.vision.*} 配置驱动，用于图片/多模态理解。</li>
 * </ul>
 * 两个 Bean 都用 {@link RateLimitFallbackChatModel} 包装：免费模型高峰期常返回 429，
 * 在重试窗口内自动退避重试，业务侧无需感知。
 * </p>
 */
@Configuration
@EnableConfigurationProperties({
        OpenAiConnectionProperties.class,
        OpenAiChatProperties.class,
        VisionModelProperties.class
})
public class ChatModelConfiguration {

    /** 免费模型限流(429)后的重试窗口与间隔（毫秒），与视觉模型配置保持一致 */
    private static final long RATE_LIMIT_RETRY_TIMEOUT_MS = 180_000L;
    private static final long RATE_LIMIT_RETRY_BACKOFF_MS = 2_000L;

    /**
     * 主对话模型（智谱 GLM-4.7-Flash，免费），复刻 Spring AI OpenAI Chat 自动配置的构造逻辑。
     * 标记 {@code @Primary}，使未显式指定 {@code @Qualifier} 的 {@code ChatModel}
     * 注入点（QA 评分、流式客户端、Agent 等）都走这个模型。
     */
    @Bean
    @Primary
    public ChatModel openAiChatModel(
            OpenAiConnectionProperties connectionProperties,
            OpenAiChatProperties chatProperties,
            ToolCallingManager toolCallingManager,
            RetryTemplate retryTemplate,
            ObservationRegistry observationRegistry,
            ObjectProvider<RestClient.Builder> restClientBuilderProvider,
            ObjectProvider<WebClient.Builder> webClientBuilderProvider,
            ResponseErrorHandler responseErrorHandler
    ) {
        String baseUrl = StringUtils.hasText(chatProperties.getBaseUrl())
                ? chatProperties.getBaseUrl()
                : connectionProperties.getBaseUrl();
        String apiKey = StringUtils.hasText(chatProperties.getApiKey())
                ? chatProperties.getApiKey()
                : connectionProperties.getApiKey();
        OpenAiApi openAiApi = OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(new SimpleApiKey(apiKey))
                .completionsPath(chatProperties.getCompletionsPath())
                .embeddingsPath("/v1/embeddings")
                .restClientBuilder(restClientBuilderProvider.getIfAvailable(RestClient::builder))
                .webClientBuilder(webClientBuilderProvider.getIfAvailable(WebClient::builder))
                .responseErrorHandler(responseErrorHandler)
                .build();
        OpenAiChatModel primaryChatModel = OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(chatProperties.getOptions())
                .toolCallingManager(toolCallingManager)
                .retryTemplate(retryTemplate)
                .observationRegistry(observationRegistry)
                .build();
        // 智谱免费模型高峰期频繁返回 429，统一由限流重试包装器兜底
        return new RateLimitFallbackChatModel(
                List.of(primaryChatModel), RATE_LIMIT_RETRY_TIMEOUT_MS, RATE_LIMIT_RETRY_BACKOFF_MS);
    }

    /**
     * 智谱免费视觉模型专用 ChatModel（GLM-4.6V-Flash）。
     * <p>使用 {@link GlmMediaChatModel} 直接构造智谱兼容的请求体，支持图片、
     * 视频、文件三种媒体输入；由 {@link RateLimitFallbackChatModel} 包装，
     * 限流(429)时在重试窗口内不限次数重试直到返回。</p>
     */
    @Bean
    public ChatModel glmVisionChatModel(
            VisionModelProperties properties,
            ToolCallingManager toolCallingManager,
            RetryTemplate retryTemplate,
            ObservationRegistry observationRegistry
    ) {
        OpenAiApi openAiApi = OpenAiApi.builder()
                .baseUrl(properties.getBaseUrl())
                .apiKey(properties.getApiKey())
                .completionsPath(properties.getCompletionsPath())
                .embeddingsPath("/v1/embeddings")
                .build();
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(properties.getModel().trim())
                .build();
        ChatModel visionModel = new GlmMediaChatModel(openAiApi, options, toolCallingManager);
        return new RateLimitFallbackChatModel(
                List.of(visionModel), properties.getRetryTimeoutMs(), properties.getRetryBackoffMs());
    }
}
