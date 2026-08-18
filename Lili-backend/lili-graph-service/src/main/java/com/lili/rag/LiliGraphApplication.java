package com.lili.rag;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.ComponentScan;

/**
 * 知识图谱服务启动类。
 * 监听端口 10070，以 lili-graph-service 注册到 Nacos。
 */
@SpringBootApplication
@ComponentScan(basePackages = {
        "com.lili.rag.common",
        "com.lili.rag.auth",
        "com.lili.rag.graph",
        "com.lili.rag.api"
})
@MapperScan("com.lili.rag.graph.mapper")
@EnableDiscoveryClient
@EnableFeignClients(basePackages = "com.lili.rag.api.client")
public class LiliGraphApplication {

    public static void main(String[] args) {
        SpringApplication.run(LiliGraphApplication.class, args);
    }
}
