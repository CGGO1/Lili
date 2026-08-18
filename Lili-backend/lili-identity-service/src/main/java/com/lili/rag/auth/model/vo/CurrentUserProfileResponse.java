package com.lili.rag.auth.model.vo;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.enums.SystemRole;

/**
 * 当前用户信息响应。
 */
public record CurrentUserProfileResponse(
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

    public static CurrentUserProfileResponse from(CurrentUserService.CurrentUser currentUser) {
        return new CurrentUserProfileResponse(
                currentUser.userId(),
                currentUser.userCode(),
                currentUser.username(),
                currentUser.email(),
                currentUser.displayName(),
                currentUser.avatar(),
                currentUser.phone(),
                currentUser.bio(),
                currentUser.systemRole(),
                currentUser.mustChangePassword()
        );
    }
}
