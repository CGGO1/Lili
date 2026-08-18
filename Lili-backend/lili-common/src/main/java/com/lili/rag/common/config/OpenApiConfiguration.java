package com.lili.rag.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Knife4j / SpringDoc OpenAPI 配置，支持 Bearer JWT 认证。
 * <p>
 * 页面右上角点 🔒 Authorize，粘贴 accessToken（纯 token，不加 Bearer 前缀），
 * 点 Authorize 确认后所有接口自动携带 Authorization header。
 */
@Configuration
public class OpenApiConfiguration {

    /** 安全方案名称，与 Knife4j 右上角 Authorize 弹窗一一对应。 */
    private static final String SECURITY_SCHEME_NAME = "bearer-jwt";

    @Bean
    OpenAPI liliOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Lili API")
                        .description("Lili 知识库平台接口文档")
                        .version("1.0.0"))
                .components(new Components()
                        .addSecuritySchemes(SECURITY_SCHEME_NAME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("粘贴登录返回的 accessToken（纯 token，不加 Bearer 前缀）")))
                .addSecurityItem(new SecurityRequirement().addList(SECURITY_SCHEME_NAME));
    }
}
