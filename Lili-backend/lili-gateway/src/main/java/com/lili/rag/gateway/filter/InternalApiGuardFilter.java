package com.lili.rag.gateway.filter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 内部接口防护过滤器。
 * <p>
 * 各服务的 {@code /internal/**} 是给兄弟服务调用的裸接口，不做完整的业务鉴权
 * （例如 knowledge 的 {@code /internal/documents/visible-ids} 可以传任意 userId 查询）。
 * 这类接口一旦从公网可达就是越权漏洞。
 * </p>
 * <p>
 * 因此网关在此做两道拦截：
 * <ol>
 *   <li>外部请求访问 {@code /internal/**} 一律 404 —— 返回 404 而不是 403，
 *       是为了不向攻击者暴露「这里确实存在一个内部接口」；</li>
 *   <li>剥离外部请求伪造的 {@code X-Lili-Internal} / {@code X-Lili-User-Id} 头，
 *       防止绕过下游服务的身份判断。</li>
 * </ol>
 * </p>
 */
@Slf4j
@Component
public class InternalApiGuardFilter implements GlobalFilter, Ordered {

    private static final String INTERNAL_PATH_PREFIX = "/internal/";
    private static final String INTERNAL_HEADER = "X-Lili-Internal";
    private static final String USER_ID_HEADER = "X-Lili-User-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getURI().getPath();

        if (path.contains(INTERNAL_PATH_PREFIX)) {
            log.warn("拦截到来自外部的内部接口访问: {} {}", request.getMethod(), path);
            ServerHttpResponse response = exchange.getResponse();
            response.setStatusCode(HttpStatus.NOT_FOUND);
            return response.setComplete();
        }

        // 剥离伪造的内部标识头，服务间调用不经过网关，因此这些头只可能来自外部伪造
        ServerHttpRequest sanitized = request.mutate()
                .headers(headers -> {
                    headers.remove(INTERNAL_HEADER);
                    headers.remove(USER_ID_HEADER);
                })
                .build();

        return chain.filter(exchange.mutate().request(sanitized).build());
    }

    @Override
    public int getOrder() {
        // 尽可能早执行：在任何路由与鉴权逻辑之前完成清洗
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
