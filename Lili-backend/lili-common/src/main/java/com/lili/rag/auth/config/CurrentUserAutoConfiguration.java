package com.lili.rag.auth.config;

import com.lili.rag.auth.CurrentUserResolver;
import com.lili.rag.auth.JwtClaimsCurrentUserResolver;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 当前用户解析的兜底装配。
 * <p>
 * 若服务自身没有提供 {@link CurrentUserResolver}（例如 identity-service 提供了数据库实现），
 * 则回退到纯 JWT 声明解析，保证任何服务都能开箱即用地拿到当前用户。
 * </p>
 * <p>
 * 同时在此统一提供 {@link AuthProperties} 与 {@link Clock} 的 Bean 定义，
 * 使所有依赖 lili-common 的服务都能正确装配认证相关组件，无需各自重复声明。
 * </p>
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
public class CurrentUserAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(CurrentUserResolver.class)
    public CurrentUserResolver jwtClaimsCurrentUserResolver() {
        return new JwtClaimsCurrentUserResolver();
    }

    /**
     * 全局 Clock Bean，供 {@code JwtAccessTokenService} 等组件使用。
     * <p>
     * 原先仅在 identity-service 的 {@code AuthConfiguration} 中定义，导致其它服务缺少该 Bean 而无法启动。
     * 现统一在此提供，所有服务开箱即用。
     * </p>
     */
    @Bean
    public Clock liliClock() {
        return Clock.systemDefaultZone();
    }
}
