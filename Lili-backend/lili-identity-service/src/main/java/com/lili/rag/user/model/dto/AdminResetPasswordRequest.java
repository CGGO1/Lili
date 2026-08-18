package com.lili.rag.user.model.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 管理员重置指定用户密码的请求。
 */
public record AdminResetPasswordRequest(
        @NotBlank(message = "新密码不能为空")
        String newPassword,

        /**
         * 重置后是否强制该用户在下次登录时修改密码。
         * 未提供时默认为 true。
         */
        Boolean mustChangePassword
) {
}
