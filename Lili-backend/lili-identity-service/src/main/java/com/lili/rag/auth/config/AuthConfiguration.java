package com.lili.rag.auth.config;

import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.auth.service.PasswordHasher;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.nio.charset.StandardCharsets;

/**
 * 认证模块配置，注册 PasswordHasher Bean。
 * <p>
 * 注：{@code Clock} Bean 已统一由 lili-common 的 {@code CurrentUserAutoConfiguration} 提供，
 * 此处不再重复定义，避免多服务下出现重复的 Clock Bean。
 * </p>
 */
@Configuration
@EnableConfigurationProperties(AuthProperties.class)
public class AuthConfiguration {

    /** BCrypt 最大输入字节数 */
    private static final int BCRYPT_MAX_INPUT_BYTES = 72;

    /** 基于 BCrypt 的密码哈希实现 */
    @Bean
    PasswordHasher defaultPasswordHasher() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        return new PasswordHasher() {
            @Override
            public String hash(String rawPassword) {
                validateInputLength(rawPassword);
                return encoder.encode(rawPassword);
            }

            @Override
            public boolean matches(String rawPassword, String passwordHash) {
                validateInputLength(rawPassword);
                return encoder.matches(rawPassword, passwordHash);
            }

            private void validateInputLength(String rawValue) {
                if (rawValue == null || rawValue.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_INPUT_BYTES) {
                    throw new BusinessException("密码长度超过安全上限，请控制在 72 字节以内");
                }
            }
        };
    }
}
