package com.lili.rag.group.controller;

import com.lili.rag.common.api.ApiResponse;
import com.lili.rag.common.log.OperationLog;
import com.lili.rag.group.model.dto.CreateGroupRequest;
import com.lili.rag.group.model.dto.CreateInvitationRequest;
import com.lili.rag.group.model.dto.UpdateMemberRoleRequest;
import com.lili.rag.group.model.vo.GroupMemberResponse;
import com.lili.rag.group.model.vo.MySentInvitationResponse;
import com.lili.rag.group.service.GroupDeleteService;
import com.lili.rag.group.service.GroupManagementService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 群组管理控制器，提供群组创建、成员管理、邀请管理等接口。
 */
@OperationLog
@RestController
@RequestMapping("/api/groups")
public class GroupManagementController {

    private final GroupManagementService groupManagementService;
    private final GroupDeleteService groupDeleteService;

    public GroupManagementController(GroupManagementService groupManagementService, GroupDeleteService groupDeleteService) {
        this.groupManagementService = groupManagementService;
        this.groupDeleteService = groupDeleteService;
    }

    /** 创建新群组 */
    @PostMapping
    public ApiResponse<Long> createGroup(@Valid @RequestBody CreateGroupRequest createGroupRequest) {
        return ApiResponse.success(groupManagementService.createGroup(createGroupRequest));
    }

    /** 创建群组邀请 */
    @PostMapping("/{groupId}/invitations")
    public ApiResponse<Long> createInvitation(
            @PathVariable Long groupId,
            @Valid @RequestBody CreateInvitationRequest createInvitationRequest
    ) {
        return ApiResponse.success(groupManagementService.createInvitation(groupId, createInvitationRequest));
    }

    /** 查询当前用户发出的所有邀请 */
    @GetMapping("/invitations/my-sent")
    public ApiResponse<List<MySentInvitationResponse>> listMySentInvitations() {
        return ApiResponse.success(groupManagementService.listMySentInvitations());
    }

    /** 查询群组成员列表 */
    @GetMapping("/{groupId}/members")
    public ApiResponse<List<GroupMemberResponse>> listMembers(@PathVariable Long groupId) {
        return ApiResponse.success(groupManagementService.listMembers(groupId));
    }

    /** 移除群组成员 */
    @DeleteMapping("/{groupId}/members/{userId}")
    public ApiResponse<Void> removeMember(
            @PathVariable Long groupId,
            @PathVariable Long userId
    ) {
        groupManagementService.removeMember(groupId, userId);
        return ApiResponse.success(null);
    }

    /** 修改群组成员角色（OWNER 可操作；不能修改所有者、不能设为所有者） */
    @PutMapping("/{groupId}/members/{userId}/role")
    public ApiResponse<Void> updateMemberRole(
            @PathVariable Long groupId,
            @PathVariable Long userId,
            @Valid @RequestBody UpdateMemberRoleRequest request
    ) {
        groupManagementService.updateMemberRole(groupId, userId, request.role());
        return ApiResponse.success(null);
    }

    /** 退出群组 */
    @PostMapping("/{groupId}/leave")
    public ApiResponse<Void> leaveGroup(@PathVariable Long groupId) {
        groupManagementService.leaveGroup(groupId);
        return ApiResponse.success(null);
    }

    /** 彻底删除群组（仅群主本人且无任何文档时可用，清空该群组在系统中的所有痕迹） */
    @DeleteMapping("/{groupId}")
    public ApiResponse<Void> deleteGroup(@PathVariable Long groupId) {
        groupDeleteService.deleteGroup(groupId);
        return ApiResponse.success(null);
    }
}
