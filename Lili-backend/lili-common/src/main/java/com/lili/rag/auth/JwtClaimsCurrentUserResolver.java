package com.lili.rag.auth;

import com.lili.rag.common.security.AuthenticatedUser;

/**
 * 默认的 {@link CurrentUserResolver} 实现：完全基于 JWT 声明构造用户画像。
 * <p>
 * 不查库、不发远程调用，因此适合被高频调用的业务服务
 * （knowledge / ingestion / retrieval / qa / metrics）。
 * </p>
 * <p>
 * <b>取舍：</b>JWT 中只携带 {@code userId / userCode / displayName / systemRole /
 * mustChangePassword}，因此 {@code email / avatar / phone / bio} 返回 {@code null}。
 * 业务服务若确实需要完整档案，应显式调用 identity-service 的用户查询接口，
 * 而不是依赖本方法——这样调用成本在代码上是可见的。
 * </p>
 */
public class JwtClaimsCurrentUserResolver implements CurrentUserResolver {

    @Override
    public CurrentUserService.CurrentUser resolve(AuthenticatedUser authenticatedUser) {
        return new CurrentUserService.CurrentUser(
                authenticatedUser.userId(),
                authenticatedUser.userCode(),
                authenticatedUser.displayName(),
                null,
                authenticatedUser.displayName(),
                null,
                null,
                null,
                authenticatedUser.systemRole(),
                authenticatedUser.mustChangePassword()
        );
    }
}
