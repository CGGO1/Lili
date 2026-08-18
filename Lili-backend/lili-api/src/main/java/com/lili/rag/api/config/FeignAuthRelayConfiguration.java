package com.lili.rag.api.config;

import com.lili.rag.common.security.AuthenticatedUser;
import com.lili.rag.common.security.UserContext;
import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Feign 调用的身份透传。
 * <p>
 * 服务间调用必须携带调用者身份，否则下游无法做权限判断，会退化成「内网即可信」的裸奔状态。
 * 这里做两件事：
 * <ol>
 *   <li>透传原始 {@code Authorization} 头，下游用同一把 JWT 密钥本地校验，无需回访 identity；</li>
 *   <li>额外带上 {@code X-Lili-User-Id}，用于异步线程（如 SSE 推流、@Async）中
 *       {@code RequestContextHolder} 已失效、但 {@link UserContext} 仍有值的场景。</li>
 * </ol>
 * </p>
 */
@Configuration(proxyBeanMethods = false)
public class FeignAuthRelayConfiguration {

    /** 内部调用标识头，网关会拒绝携带该头的外部请求 */
    public static final String INTERNAL_CALL_HEADER = "X-Lili-Internal";
    public static final String USER_ID_HEADER = "X-Lili-User-Id";

    @Bean
    public RequestInterceptor liliFeignAuthRelayInterceptor() {
        return template -> {
            template.header(INTERNAL_CALL_HEADER, "1");

            ServletRequestAttributes attributes =
                    (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attributes != null) {
                HttpServletRequest request = attributes.getRequest();
                String authorization = request.getHeader("Authorization");
                if (authorization != null && !authorization.isBlank()) {
                    template.header("Authorization", authorization);
                }
            }

            AuthenticatedUser current = UserContext.get();
            if (current != null && current.userId() != null) {
                template.header(USER_ID_HEADER, String.valueOf(current.userId()));
            }
        };
    }
}
