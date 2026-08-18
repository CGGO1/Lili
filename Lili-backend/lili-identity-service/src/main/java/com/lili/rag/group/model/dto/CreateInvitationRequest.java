package com.lili.rag.group.model.dto;

import com.lili.rag.common.enums.GroupRole;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 创建群组邀请请求。
 */
public record CreateInvitationRequest(
        /** 被邀请用户 ID */
        @NotNull(message = "被邀请用户不能为空")
        @Positive(message = "被邀请用户非法")
        Long inviteeUserId,
        /** 邀请时指定的群组内角色（ADMIN 或 MEMBER），为空时默认为 MEMBER */
        GroupRole role
) {
}
