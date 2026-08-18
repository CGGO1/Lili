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
 * 系统同时接入两个 OpenAI 兼容端点：
 * <ul>
 *   <li>{@code openAiChatModel}：主对话模型（DeepSeek），{@code @Primary}，由
 *       {@code spring.ai.openai.*} 配置驱动，等价于 Spring AI 的 OpenAiChatAutoConfiguration；
 *       由于要新增第二个 {@link OpenAiChatModel} Bean，已显式排除自动配置以避免注入歧义。</li>
 *   <li>{@code glmVisionChatModel}：智谱免费视觉模型（GLM-4.6V-Flash），由
 *       {@code lili.chat.vision.*} 配置驱动，用于图片/多模态理解。</li>
 * </ul>
 * </p>
 */
@Configuration
@EnableConfigurationProperties({
        OpenAiConnectionProperties.class,
        OpenAiChatProperties.class,
        VisionModelProperties.class
})
public class ChatModelConfiguration {

    /**
     * 主对话模型（DeepSeek），复刻 Spring AI OpenAI Chat 自动配置的构造逻辑。
     * 标记 {@code @Primary}，使未显式指定 {@code @Qualifier} 的 {@code ChatModel}
     * 注入点（QA 评分、流式客户端、Agent 等）继续使用 DeepSeek。
     */
    @Bean
    @Primary
    public OpenAiChatModel openAiChatModel(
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
        return OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(chatProperties.getOptions())
                .toolCallingManager(toolCallingManager)
                .retryTemplate(retryTemplate)
                .observationRegistry(observationRegistry)
                .build();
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
