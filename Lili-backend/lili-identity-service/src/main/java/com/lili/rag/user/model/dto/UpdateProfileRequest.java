package com.lili.rag.user.model.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

/**
 * 当前用户更新个人资料请求。
 */
public record UpdateProfileRequest(
        @Size(max = 128, message = "昵称最多 128 个字符")
        String displayName,

        @Size(max = 512, message = "头像 URL 过长")
        String avatar,

        @Email(message = "邮箱格式不正确")
        @Size(max = 128, message = "邮箱最多 128 个字符")
        String email,

        @Size(max = 32, message = "手机号最多 32 个字符")
        String phone,

        @Size(max = 512, message = "简介最多 512 个字符")
        String bio
) {
}
