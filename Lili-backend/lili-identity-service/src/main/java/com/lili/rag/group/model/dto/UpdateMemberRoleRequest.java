package com.lili.rag.group.model.dto;

import com.lili.rag.common.enums.GroupRole;

/**
 * 修改群组成员角色请求。
 */
public record UpdateMemberRoleRequest(
        /** 目标角色（ADMIN 或 MEMBER），不能设置为 OWNER */
        GroupRole role
) {
}
