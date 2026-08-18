package com.lili.rag.auth.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 认证相关配置属性，前缀 {@code lili.rag.auth}。
 */
@Validated
@ConfigurationProperties(prefix = "lili.rag.auth")
@Data
public class AuthProperties {

    /** JWT 签发者 */
    @NotBlank
    private String issuer = "lili-rag";

    /** Access token 有效期（分钟） */
    @Min(1)
    private int accessTokenExpireMinutes = 30;

    /** Refresh token 有效期（天） */
    @Min(1)
    private int refreshTokenExpireDays = 14;

    /** JWT HMAC 签名密钥，至少 32 字节（HS256 要求密钥长度不低于 256 bit） */
    @NotBlank
    @Size(min = 32, message = "jwtSecret 长度至少 32 个字符（256 bit）")
    @ToString.Exclude
    private String jwtSecret;

    /** Refresh token Cookie 名称 */
    @NotBlank
    private String refreshCookieName = "LILI_RAG_REFRESH_TOKEN";

    /** Refresh token Cookie 是否仅 HTTPS 发送（生产环境应设为 true） */
    private boolean refreshCookieSecure = true;

    /** 连续登录失败达到该次数后锁定账号 */
    @Min(1)
    private int loginMaxFailedAttempts = 5;

    /** 账号锁定时长（分钟） */
    @Min(1)
    private int loginLockoutMinutes = 15;

}
