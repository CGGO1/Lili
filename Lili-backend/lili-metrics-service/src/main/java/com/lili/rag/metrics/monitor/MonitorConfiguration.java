package com.lili.rag.metrics.monitor;

import io.milvus.client.MilvusServiceClient;
import io.milvus.param.ConnectParam;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

/**
 * 监控中心所需的客户端 Bean。
 * <p>
 * Milvus 客户端构造阶段只读取连接参数、不建立真实连接，因此即使 Milvus 未启动，
 * 本服务也能正常启动（探活时再捕获连接异常）。
 * </p>
 */
@Configuration
public class MonitorConfiguration {

    @Bean
    public RestTemplate monitorRestTemplate(org.springframework.boot.web.client.RestTemplateBuilder builder) {
        return builder
                .setConnectTimeout(Duration.ofSeconds(3))
                .setReadTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Bean
    public MilvusServiceClient monitorMilvusClient(MonitorProperties props) {
        MonitorProperties.Milvus m = props.getMilvus();
        ConnectParam connectParam = ConnectParam.newBuilder()
                .withHost(m.getHost())
                .withPort(m.getPort())
                .build();
        return new MilvusServiceClient(connectParam);
    }
}
