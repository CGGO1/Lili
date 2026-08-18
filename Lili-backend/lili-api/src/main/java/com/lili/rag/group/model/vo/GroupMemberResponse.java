package com.lili.rag.group.model.vo;

/**
 * 群组成员信息响应。
 */
public record GroupMemberResponse(
        /** 用户 ID */
        Long userId,
        /** 用户编码 */
        String userCode,
        /** 显示名称 */
        String displayName,
        /** 头像 URL（可能为空，前端需降级到首字母头像） */
        String avatar,
        /** 个人简介（可能为空） */
        String bio,
        /** 群组角色 */
        String role
) {
}
