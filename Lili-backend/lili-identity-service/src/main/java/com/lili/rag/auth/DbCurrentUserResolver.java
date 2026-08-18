package com.lili.rag.auth;

import com.lili.rag.common.enums.UserStatus;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.common.security.AuthenticatedUser;
import com.lili.rag.user.service.UserQueryService;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * identity-service 专用的 {@link CurrentUserResolver}：从 {@code users} 表加载完整用户档案。
 * <p>
 * 相比 {@code JwtClaimsCurrentUserResolver}，本实现额外提供：
 * <ul>
 *   <li>完整档案字段（email / avatar / phone / bio）；</li>
 *   <li><b>实时状态校验</b>——用户被删除或被禁用时立刻拒绝，
 *       不必等到 access token 自然过期。</li>
 * </ul>
 * identity-service 是用户数据的唯一属主，在这里查库既准确又不产生跨服务调用。
 * </p>
 */
@Primary
@Component
public class DbCurrentUserResolver implements CurrentUserResolver {

    private final UserQueryService userQueryService;

    public DbCurrentUserResolver(UserQueryService userQueryService) {
        this.userQueryService = userQueryService;
    }

    @Override
    public CurrentUserService.CurrentUser resolve(AuthenticatedUser authenticatedUser) {
        UserQueryService.UserRecord user = userQueryService.findById(authenticatedUser.userId());
        if (user == null) {
            throw new BusinessException("当前用户不存在");
        }
        if (user.status() == UserStatus.DISABLED) {
            throw new BusinessException("账号已被禁用");
        }
        return new CurrentUserService.CurrentUser(
                user.userId(),
                user.userCode(),
                user.username(),
                user.email(),
                user.displayName(),
                user.avatar(),
                user.phone(),
                user.bio(),
                user.systemRole(),
                user.mustChangePassword()
        );
    }
}
