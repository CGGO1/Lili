package com.lili.rag.auth;

import com.lili.rag.common.enums.SystemRole;
import com.lili.rag.common.exception.ForbiddenException;
import com.lili.rag.common.exception.UnauthorizedException;
import com.lili.rag.common.security.AuthenticatedUser;
import com.lili.rag.common.security.UserContext;
import org.springframework.stereotype.Service;

/**
 * 当前用户服务，通过 {@link UserContext} 获取当前请求用户。
 * <p>
 * 依赖 {@code JwtAuthenticationFilter} 在请求进入时设置 {@link UserContext}。
 * </p>
 * <p>
 * <b>微服务改造说明：</b>本类已下沉到 {@code lili-common}，所有服务共用。
 * 用户画像的加载委托给 {@link CurrentUserResolver} SPI：
 * <ul>
 *   <li><b>默认实现</b> {@code JwtClaimsCurrentUserResolver}：直接用 JWT 声明构造，
 *       零远程调用、零数据库查询，适用于 knowledge / ingestion / retrieval / qa / metrics 等服务；</li>
 *   <li><b>identity-service</b> 覆写为数据库实现 {@code DbCurrentUserResolver}，
 *       可返回 email / avatar / phone / bio 等完整档案并校验账号状态。</li>
 * </ul>
 * 这样既避免了每个请求都跨服务调用 identity，又保证了鉴权语义在全链路一致。
 * </p>
 */
@Service
public class CurrentUserService {

    private final CurrentUserResolver currentUserResolver;

    public CurrentUserService(CurrentUserResolver currentUserResolver) {
        this.currentUserResolver = currentUserResolver;
    }

    /** 获取当前登录用户，未登录抛出 401 */
    public CurrentUser getRequiredCurrentUser() {
        AuthenticatedUser authenticatedUser = UserContext.get();
        if (authenticatedUser == null) {
            throw new UnauthorizedException("当前请求未登录");
        }
        return currentUserResolver.resolve(authenticatedUser);
    }

    /** 要求当前用户为系统管理员，否则抛出 403 */
    public CurrentUser requireSystemAdmin() {
        CurrentUser currentUser = getRequiredCurrentUser();
        if (currentUser.systemRole() != SystemRole.ADMIN) {
            throw new ForbiddenException("当前用户不是系统管理员");
        }
        return currentUser;
    }

    /** 要求当前用户为已登录用户（ADMIN 或 USER 均可），未登录抛出 401，账号禁用抛出业务异常 */
    public CurrentUser requireBusinessUser() {
        // 系统管理员同样可以访问业务区，方便调试和统一管理
        return getRequiredCurrentUser();
    }

    /** 当前登录用户信息 */
    public record CurrentUser(
            Long userId,
            String userCode,
            String username,
            String email,
            String displayName,
            String avatar,
            String phone,
            String bio,
            SystemRole systemRole,
            boolean mustChangePassword
    ) {
        public CurrentUser(Long userId, String userCode, String username, String email, String displayName) {
            this(userId, userCode, username, email, displayName, null, null, null, SystemRole.USER, false);
        }
    }
}
