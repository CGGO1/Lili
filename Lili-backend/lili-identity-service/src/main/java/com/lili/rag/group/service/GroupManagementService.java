package com.lili.rag.group.service;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.group.mq.GroupEventPublisher;
import com.lili.rag.common.enums.GroupInvitationStatus;
import com.lili.rag.common.enums.GroupRole;
import com.lili.rag.common.enums.GroupStatus;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.group.mapper.GroupJoinRequestMapper;
import com.lili.rag.group.mapper.GroupMembershipMapper;
import com.lili.rag.group.model.entity.GroupInvitation;
import com.lili.rag.group.model.dto.CreateGroupRequest;
import com.lili.rag.group.model.dto.CreateInvitationRequest;
import com.lili.rag.group.model.vo.GroupMemberResponse;
import com.lili.rag.group.model.vo.MySentInvitationResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.UUID;

/**
 * 群组管理服务，提供群组创建、成员管理、邀请管理等功能。
 */
@Slf4j
@Service
public class GroupManagementService {

    private static final int MAX_GROUP_NAME_LENGTH = 128;
    private static final int MAX_GROUP_DESCRIPTION_LENGTH = 512;
    private final GroupMembershipMapper groupMembershipMapper;
    private final GroupJoinRequestMapper groupJoinRequestMapper;
    private final GroupMembershipService groupMembershipService;
    private final CurrentUserService currentUserService;
    private final GroupEventPublisher groupEventPublisher;

    public GroupManagementService(
            GroupMembershipMapper groupMembershipMapper,
            GroupJoinRequestMapper groupJoinRequestMapper,
            GroupMembershipService groupMembershipService,
            CurrentUserService currentUserService,
            GroupEventPublisher groupEventPublisher
    ) {
        this.groupMembershipMapper = groupMembershipMapper;
        this.groupJoinRequestMapper = groupJoinRequestMapper;
        this.groupMembershipService = groupMembershipService;
        this.currentUserService = currentUserService;
        this.groupEventPublisher = groupEventPublisher;
    }

    /** 创建新群组，创建者自动成为 OWNER */
    @Transactional
    public Long createGroup(CreateGroupRequest createGroupRequest) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        String groupName = requireGroupName(createGroupRequest.name());
        String description = normalizeDescription(createGroupRequest.description());
        Long groupId = groupMembershipMapper.insertGroupReturningId(
                buildGroupCode(),
                groupName,
                description,
                currentUser.userId(),
                GroupStatus.ACTIVE.name()
        );
        groupMembershipMapper.insertMembership(groupId, currentUser.userId(), GroupRole.OWNER.name());
        log.info("创建群组成功: groupId={}, groupName={}, ownerUserId={}", groupId, groupName, currentUser.userId());
        // 广播建群事件，由 qa-service 幂等补建聊天室。
        // 不走同步调用：聊天室是群组的附属设施，不应因 qa 抖动而否决建群。
        groupEventPublisher.publishGroupCreated(groupId, groupName, currentUser.userId());
        return groupId;
    }

    /** 创建群组邀请（OWNER / ADMIN 可操作） */
    @Transactional
    public Long createInvitation(Long groupId, CreateInvitationRequest createInvitationRequest) {
        Long requiredGroupId = requirePositiveId(groupId, "groupId 非法");
        Long inviteeUserId = requirePositiveId(createInvitationRequest.inviteeUserId(), "被邀请用户非法");
        GroupRole targetRole = normalizeInvitationRole(createInvitationRequest.role());
        CurrentUserService.CurrentUser currentUser = groupMembershipService.requireGroupUploader(requiredGroupId);
        rejectMissingUser(inviteeUserId);
        rejectDuplicateInvitationTarget(requiredGroupId, inviteeUserId);
        Long invitationId = groupMembershipMapper.insertPendingInvitationReturningId(
                requiredGroupId,
                currentUser.userId(),
                inviteeUserId,
                targetRole.name(),
                GroupInvitationStatus.PENDING.name()
        );
        log.info("创建群组邀请: groupId={}, inviterUserId={}, inviteeUserId={}, role={}, invitationId={}",
                requiredGroupId, currentUser.userId(), inviteeUserId, targetRole, invitationId);
        return invitationId;
    }

    /** 接受群组邀请 */
    @Transactional
    public void acceptInvitation(Long invitationId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        Invitation invitation = loadInvitation(invitationId);
        requireInvitee(currentUser, invitation);
        requirePending(invitation);
        rejectExistingMembership(invitation.groupId(), invitation.inviteeUserId());
        groupMembershipMapper.insertMembership(
                invitation.groupId(),
                invitation.inviteeUserId(),
                invitation.role() != null ? invitation.role().name() : GroupRole.MEMBER.name()
        );
        updateInvitationStatus(invitation.id(), GroupInvitationStatus.ACCEPTED);
        log.info("接受群组邀请: invitationId={}, groupId={}, userId={}, role={}", invitation.id(), invitation.groupId(), invitation.inviteeUserId(), invitation.role());
    }

    /** 拒绝群组邀请 */
    @Transactional
    public void rejectInvitation(Long invitationId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        Invitation invitation = loadInvitation(invitationId);
        requireInvitee(currentUser, invitation);
        requirePending(invitation);
        updateInvitationStatus(invitation.id(), GroupInvitationStatus.REJECTED);
        log.info("拒绝群组邀请: invitationId={}, groupId={}, userId={}", invitation.id(), invitation.groupId(), invitation.inviteeUserId());
    }

    /** 取消群组邀请（仅群组 OWNER 可操作） */
    @Transactional
    public void cancelInvitation(Long invitationId) {
        Invitation invitation = loadInvitation(invitationId);
        groupMembershipService.requireGroupOwner(invitation.groupId());
        requirePending(invitation);
        updateInvitationStatus(invitation.id(), GroupInvitationStatus.CANCELED);
        log.info("取消群组邀请: invitationId={}, groupId={}", invitation.id(), invitation.groupId());
    }

    /** 查询当前用户发出的所有邀请 */
    public List<MySentInvitationResponse> listMySentInvitations() {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        return groupMembershipMapper.selectSentInvitationsByInviterUserId(currentUser.userId());
    }

    /** 查询群组成员列表（任意活跃成员或系统管理员可查） */
    public List<GroupMemberResponse> listMembers(Long groupId) {
        Long requiredGroupId = requirePositiveId(groupId, "groupId 非法");
        groupMembershipService.requireGroupReadable(requiredGroupId);
        // 公开文档区：全员可读，成员列表对全体活跃用户可见
        if (groupMembershipService.isPublicGroup(requiredGroupId)) {
            return groupMembershipMapper.selectAllActiveUsersAsMembers(requiredGroupId);
        }
        return groupMembershipMapper.selectMembersByGroupId(requiredGroupId);
    }

    /** 移除群组成员（OWNER / ADMIN 可操作；不能移除 OWNER，ADMIN 不能移除其他 ADMIN） */
    @Transactional
    public void removeMember(Long groupId, Long userId) {
        Long requiredGroupId = requirePositiveId(groupId, "groupId 非法");
        Long requiredUserId = requirePositiveId(userId, "成员用户非法");
        CurrentUserService.CurrentUser currentUser = groupMembershipService.requireGroupUploader(requiredGroupId);
        String role = groupMembershipMapper.selectActiveMembershipRole(requiredUserId, requiredGroupId);
        if (role == null) {
            throw new BusinessException("成员不存在");
        }
        if (GroupRole.OWNER.name().equals(role)) {
            throw new BusinessException("不能移除 OWNER");
        }
        // ADMIN 只能移除 MEMBER，不能移除其他 ADMIN
        String myRole = groupMembershipMapper.selectActiveMembershipRole(currentUser.userId(), requiredGroupId);
        if (GroupRole.ADMIN.name().equals(myRole) && GroupRole.ADMIN.name().equals(role)) {
            throw new BusinessException("管理员不能移除其他管理员");
        }
        groupMembershipMapper.deleteMembership(requiredGroupId, requiredUserId);
        log.info("移除群组成员: groupId={}, userId={}", requiredGroupId, requiredUserId);
    }

    /** 修改群组成员角色（仅 OWNER 可操作；不能修改/设置 OWNER） */
    @Transactional
    public void updateMemberRole(Long groupId, Long userId, GroupRole targetRole) {
        Long requiredGroupId = requirePositiveId(groupId, "groupId 非法");
        Long requiredUserId = requirePositiveId(userId, "成员用户非法");
        GroupRole normalizedRole = normalizeMemberRole(targetRole);
        groupMembershipService.requireGroupOwner(requiredGroupId);
        String currentRole = groupMembershipMapper.selectActiveMembershipRole(requiredUserId, requiredGroupId);
        if (currentRole == null) {
            throw new BusinessException("成员不存在");
        }
        if (GroupRole.OWNER.name().equals(currentRole)) {
            throw new BusinessException("不能修改所有者的角色");
        }
        groupMembershipMapper.updateMembershipRole(requiredGroupId, requiredUserId, normalizedRole.name());
        log.info("修改成员角色: groupId={}, userId={}, role={}", requiredGroupId, requiredUserId, normalizedRole);
    }

    /** 退出群组（OWNER 不能退出自己的组） */
    @Transactional
    public void leaveGroup(Long groupId) {
        Long requiredGroupId = requirePositiveId(groupId, "groupId 非法");
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        String role = groupMembershipMapper.selectActiveMembershipRole(currentUser.userId(), requiredGroupId);
        if (role == null) {
            throw new BusinessException("当前用户不是目标群组成员");
        }
        if (GroupRole.OWNER.name().equals(role)) {
            throw new BusinessException("OWNER 不能退出自己的组");
        }
        groupMembershipMapper.deleteMembership(requiredGroupId, currentUser.userId());
        log.info("退出群组: groupId={}, userId={}", requiredGroupId, currentUser.userId());
    }

    private void rejectDuplicateInvitationTarget(Long groupId, Long inviteeUserId) {
        rejectExistingMembership(groupId, inviteeUserId);
        if (hasRows(groupMembershipMapper.countPendingInvitation(groupId, inviteeUserId))) {
            throw new BusinessException("已存在待处理邀请");
        }
        if (hasRows(groupJoinRequestMapper.countPendingJoinRequest(groupId, inviteeUserId))) {
            throw new BusinessException("该用户已有待处理加入申请，请先审批申请");
        }
    }

    private void rejectExistingMembership(Long groupId, Long inviteeUserId) {
        if (hasRows(groupMembershipMapper.countMembershipByGroupIdAndUserId(groupId, inviteeUserId))) {
            throw new BusinessException("被邀请人已是群组成员");
        }
    }

    private void rejectMissingUser(Long userId) {
        if (!hasRows(groupMembershipMapper.countUserById(userId))) {
            throw new BusinessException("被邀请用户不存在");
        }
    }

    private Invitation loadInvitation(Long invitationId) {
        Long requiredInvitationId = requirePositiveId(invitationId, "邀请ID非法");
        GroupInvitation entity = groupMembershipMapper.selectInvitationById(requiredInvitationId);
        if (entity == null) {
            throw new BusinessException("邀请不存在");
        }
        return new Invitation(
                entity.getId(),
                entity.getGroupId(),
                entity.getInviterUserId(),
                entity.getInviteeUserId(),
                entity.getRole(),
                entity.getStatus().name()
        );
    }

    private void requireInvitee(CurrentUserService.CurrentUser currentUser, Invitation invitation) {
        if (!currentUser.userId().equals(invitation.inviteeUserId())) {
            throw new BusinessException("无权处理该邀请");
        }
    }

    private void requirePending(Invitation invitation) {
        if (!GroupInvitationStatus.PENDING.name().equals(invitation.status())) {
            throw new BusinessException("邀请已处理");
        }
    }

    private void updateInvitationStatus(Long invitationId, GroupInvitationStatus status) {
        int updated = groupMembershipMapper.updateInvitationStatus(
                invitationId,
                GroupInvitationStatus.PENDING.name(),
                status.name()
        );
        if (updated == 0) {
            throw new BusinessException("邀请已处理");
        }
    }

    private String requireGroupName(String name) {
        if (!StringUtils.hasText(name)) {
            throw new BusinessException("组名称不能为空");
        }
        String trimmedName = name.trim();
        if (trimmedName.length() > MAX_GROUP_NAME_LENGTH) {
            throw new BusinessException("组名称不能超过 128");
        }
        return trimmedName;
    }

    private String normalizeDescription(String description) {
        if (!StringUtils.hasText(description)) {
            return "";
        }
        String trimmedDescription = description.trim();
        if (trimmedDescription.length() > MAX_GROUP_DESCRIPTION_LENGTH) {
            throw new BusinessException("组描述不能超过 512");
        }
        return trimmedDescription;
    }

    private Long requirePositiveId(Long id, String message) {
        if (id == null || id <= 0) {
            throw new BusinessException(message);
        }
        return id;
    }

    private String buildGroupCode() {
        return "group-" + UUID.randomUUID().toString().replace("-", "");
    }

    private boolean hasRows(Long count) {
        return count != null && count > 0;
    }

    /** 将邀请角色规范化为允许值：本平台仅群组所有者为管理员，邀请只能以普通成员身份加入 */
    private GroupRole normalizeInvitationRole(GroupRole role) {
        return GroupRole.MEMBER;
    }

    /** 将成员目标角色规范化为允许值：仅允许 MEMBER（OWNER 不可改，且不可设置其他管理员） */
    private GroupRole normalizeMemberRole(GroupRole role) {
        if (role == null) {
            throw new BusinessException("角色不能为空");
        }
        if (GroupRole.OWNER == role) {
            throw new BusinessException("不能将成员设置为所有者");
        }
        if (GroupRole.ADMIN == role) {
            throw new BusinessException("本平台仅群组所有者为管理员，无法设置其他管理员");
        }
        return GroupRole.MEMBER;
    }

    /** 邀请信息（内部使用） */
    private record Invitation(
            /** 邀请 ID */
            Long id,
            /** 群组 ID */
            Long groupId,
            /** 邀请人用户 ID */
            Long inviterUserId,
            /** 被邀请人用户 ID */
            Long inviteeUserId,
            /** 邀请时指定的角色 */
            GroupRole role,
            /** 邀请状态 */
            String status
    ) {
    }
}
