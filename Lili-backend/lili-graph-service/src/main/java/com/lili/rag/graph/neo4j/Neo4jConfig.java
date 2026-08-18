package com.lili.rag.graph.neo4j;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

/**
 * Neo4j 相关 Bean 配置。
 * <p>
 * Spring Boot 默认只自动注册 {@link RestTemplateBuilder}，不注册 {@link RestTemplate} Bean，
 * 而 {@link Neo4jRestClient} 的构造函数按类型注入 RestTemplate，因此这里显式提供一个。
 * </p>
 */
@Configuration
public class Neo4jConfig {

    @Bean
    public RestTemplate restTemplate(RestTemplateBuilder builder) {
        return builder.build();
    }
}
