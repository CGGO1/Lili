package com.lili.rag.auth.model.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 登录请求。
 *
 * @param loginId  登录标识（用户名或邮箱）
 * @param password 密码
 */
public record LoginRequest(
        @NotBlank(message = "登录标识不能为空")
        String loginId,
        @NotBlank(message = "密码不能为空")
        String password
) {

    /**
     * 覆写 record 默认 {@code toString()}，避免日志/异常堆栈中意外打印明文密码。
     */
    @Override
    public String toString() {
        return "LoginRequest{loginId='" + loginId + "', password='***'}";
    }
}
