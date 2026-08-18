package com.lili.rag;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;

/**
 * 网关启动类。
 * <p>
 * 监听 10000，是整个后端唯一对外暴露的端口。所有业务服务只监听内网地址，
 * 由 Nginx → Gateway → 业务服务 三级转发。
 * </p>
 * <p>
 * 网关只做与业务无关的横切关注点（路由、鉴权预检、内部接口防护、限流），
 * 不承载任何业务逻辑，因此不引入 MyBatis / Redis / MQ 等依赖。
 * </p>
 */
@SpringBootApplication
@EnableDiscoveryClient
public class LiliGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(LiliGatewayApplication.class, args);
    }
}
