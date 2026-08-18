package com.lili.rag.gateway.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 网关限流 Key 解析。
 *
 * <p>优先按已登录用户的 {@code uid}（JWT payload，无需验证签名，业务服务会做真实鉴权）
 * 作为限流维度；未登录请求（如登录接口）回退到客户端 IP。
 * 限流是防滥用/防刷的成本保护层，不替代业务鉴权。</p>
 */
@Configuration
public class GatewayRateLimitConfig {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Bean
    public KeyResolver userKeyResolver() {
        return exchange -> {
            String userId = resolveUserId(exchange);
            if (userId != null) {
                return Mono.just("user:" + userId);
            }
            return Mono.just("ip:" + resolveClientIp(exchange));
        };
    }

    /** 从 Authorization: Bearer <jwt> 的 payload 中提取 uid，解析失败返回 null。 */
    private String resolveUserId(ServerWebExchange exchange) {
        String authorization = exchange.getRequest().getHeaders().getFirst("Authorization");
        if (authorization == null
                || !authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = authorization.substring(BEARER_PREFIX.length()).trim();
        String[] segments = token.split("\\.");
        if (segments.length != 3) {
            return null;
        }
        try {
            String payload = new String(
                    Base64.getUrlDecoder().decode(segments[1]), StandardCharsets.UTF_8);
            JsonNode claims = MAPPER.readTree(payload);
            JsonNode uid = claims == null ? null : claims.get("uid");
            if (uid != null && uid.isIntegralNumber()) {
                return String.valueOf(uid.asLong());
            }
        } catch (Exception ignored) {
            // 非法的 JWT 交给业务服务拦截，这里仅用于限流维度
        }
        return null;
    }

    /** 取 X-Forwarded-For 首跳 IP，否则取直连远端地址。 */
    private String resolveClientIp(ServerWebExchange exchange) {
        String forwarded = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        if (exchange.getRequest().getRemoteAddress() != null) {
            return exchange.getRequest().getRemoteAddress().getAddress().getHostAddress();
        }
        return "unknown";
    }
}
