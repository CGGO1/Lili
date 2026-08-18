package com.lili.rag.auth;

import com.lili.rag.common.security.AuthenticatedUser;

/**
 * 当前用户解析 SPI。
 * <p>
 * 把「JWT 已验明的身份」翻译成「业务可用的用户画像」。拆分成 SPI 的原因：
 * 只有 identity-service 拥有 {@code users} 表，其它服务不应为了拿一个用户名去查它的库，
 * 更不应该每个请求都发一次 Feign 调用。
 * </p>
 *
 * @see JwtClaimsCurrentUserResolver 默认实现（纯 JWT 声明，无 IO）
 */
@FunctionalInterface
public interface CurrentUserResolver {

    /**
     * 解析当前用户。
     *
     * @param authenticatedUser JWT 校验通过后写入 {@code UserContext} 的身份信息
     * @return 业务用户画像，不可为 {@code null}
     */
    CurrentUserService.CurrentUser resolve(AuthenticatedUser authenticatedUser);
}
