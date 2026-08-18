package com.lili.rag.ai.config;

import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 自定义 Embedding 模型配置。
 * <p>
 * 项目使用本地部署的 <b>TEI（text-embeddings-inference）</b> 提供 bge-m3 向量化服务，
 * TEI 暴露 OpenAI 兼容的 {@code /v1/embeddings} 端点，因此复用 Spring AI 的
 * {@link OpenAiEmbeddingModel} 指向本地 TEI 容器即可，无需任何 API Key。
 * </p>
 * <p>
 * <b>为什么不用自动配置：</b>Spring AI 的 OpenAi Embedding 自动配置会使用
 * {@code spring.ai.openai.base-url}（此处指向 DeepSeek），与 embedding 所需的 TEI 地址冲突。
 * 因此 application.yml 中已排除 {@code OpenAiEmbeddingAutoConfiguration}，改由本配置显式创建 Bean。
 * </p>
 * <p>
 * bge-m3 输出维度固定 <b>1024</b>，与 Milvus collection 的 {@code embedding-dimension} 保持一致。
 * </p>
 */
@Configuration
public class EmbeddingModelConfiguration {

    /** TEI(bge-m3) 服务地址，如 http://localhost:8081 */
    @Value("${lili.ai.embedding.tei-base-url:http://localhost:8081}")
    private String teiBaseUrl;

    /** 向量模型名（TEI 启动时已加载 bge-m3，此处仅作 OpenAI 协议要求的 model 字段） */
    @Value("${lili.ai.embedding.model:BAAI/bge-m3}")
    private String model;

    /**
     * 创建 embedding 模型 Bean。
     * <p>该 Bean 会被 Milvus 向量存储自动配置与全局 {@link EmbeddingModel} 注入点使用。</p>
     *
     * @return 指向本地 TEI 的 {@link OpenAiEmbeddingModel}
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean(EmbeddingModel.class)
    public EmbeddingModel embeddingModel() {
        OpenAiApi openAiApi = OpenAiApi.builder()
                .baseUrl(teiBaseUrl)
                // TEI 不需要鉴权，但 OpenAiApi 要求非空 apiKey，占位即可
                .apiKey("EMPTY")
                .build();
        OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder()
                .model(model)
                .build();
        return new OpenAiEmbeddingModel(openAiApi, MetadataMode.EMBED, options);
    }
}
