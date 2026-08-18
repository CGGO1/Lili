package com.lili.rag;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 知识库服务启动类：文档元数据、分片上传、文档级 ACL
 * <p>
 * 监听端口 10020，以 lili-knowledge-service 注册到 Nacos。
 * </p>
 * <p>
 * <b>关于 {@code @ComponentScan} 显式列包：</b>共享库 lili-common / lili-engine / lili-api
 * 与本服务共用 {@code com.lili.rag} 根包，若使用默认扫描会把其它业务域的 Bean 一并加载
 * （例如让身份服务去初始化 Milvus 连接）。这里精确列出本服务真正需要的包，
 * 既避免无谓的中间件连接，也让「这个服务依赖了什么」一眼可见。
 * </p>
 */
@SpringBootApplication
@ComponentScan(basePackages = {
        "com.lili.rag.common",
        "com.lili.rag.auth",
        "com.lili.rag.document",
        // 只需要 ObjectStorage 来读写文档原文件
        "com.lili.rag.engine.storage",
        // 文档预览需要解析器工厂（定义在 lili-engine 的 ingestion.service.pipeline.parser 包下）
        "com.lili.rag.ingestion.service.pipeline.parser",
        "com.lili.rag.api"
})
@MapperScan("com.lili.rag.document.mapper")
@EnableDiscoveryClient
@EnableFeignClients(basePackages = "com.lili.rag.api.client")
@EnableAsync
@EnableScheduling
public class LiliKnowledgeApplication {

    public static void main(String[] args) {
        SpringApplication.run(LiliKnowledgeApplication.class, args);
    }
}
