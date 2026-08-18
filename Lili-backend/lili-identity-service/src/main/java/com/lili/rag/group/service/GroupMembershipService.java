package com.lili.rag.group.service;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.enums.GroupInvitationStatus;
import com.lili.rag.common.enums.GroupRole;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.group.mapper.GroupMembershipMapper;
import com.lili.rag.group.model.entity.Group;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * 群组成员关系服务，提供群组可见性查询、权限校验等功能。
 */
@Slf4j
@Service
public class GroupMembershipService {

    private static final String NON_MEMBER_MESSAGE = "当前用户不是目标群组成员";
    private static final String NON_OWNER_MESSAGE = "当前用户不是目标群组 OWNER";
    private static final String EXISTING_MEMBER_MESSAGE = "被邀请人已是群组成员";
    private static final String EXISTING_PENDING_INVITATION_MESSAGE = "已存在待处理邀请";
    private final GroupMembershipMapper groupMembershipMapper;
    private final CurrentUserService currentUserService;

    public GroupMembershipService(
            GroupMembershipMapper groupMembershipMapper,
            CurrentUserService currentUserService
    ) {
        this.groupMembershipMapper = groupMembershipMapper;
        this.currentUserService = currentUserService;
    }

    /** 查询当前用户可见的群组列表（拥有的、加入的、待处理的邀请）；系统管理员可见所有群组 */
    public GroupQueryResult listVisibleGroups() {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        // 系统管理员可见所有群组（作为 OWNER 列表返回，确保有操作权限）
        if (isSystemAdmin(currentUser)) {
            return new GroupQueryResult(
                    toVisibleGroups(groupMembershipMapper.selectAllGroups()),
                    List.of(),
                    List.of()
            );
        }
        List<VisibleGroup> joinedGroups = toVisibleGroups(
                groupMembershipMapper.selectJoinedGroupsByUserId(currentUser.userId()));
        joinedGroups = new java.util.ArrayList<>(joinedGroups);
        joinedGroups.addAll(toVisibleGroups(
                groupMembershipMapper.selectPublicGroupsByUserId(currentUser.userId())));
        return new GroupQueryResult(
                toVisibleGroups(groupMembershipMapper.selectOwnedGroupsByUserId(currentUser.userId())),
                joinedGroups,
                toPendingInvitations(groupMembershipMapper.selectPendingInvitationsByInviteeUserId(currentUser.userId()))
        );
    }

    /** 要求当前用户为目标群组成员，否则抛出异常，返回当前用户 */
    public CurrentUserService.CurrentUser requireCurrentUserMember(Long groupId) {
        return requireGroupReadable(groupId);
    }

    /** 要求当前用户可读目标群组（即为其成员或系统管理员），否则抛出异常，返回当前用户 */
    public CurrentUserService.CurrentUser requireGroupReadable(Long groupId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        // 系统管理员自动通过群组读权限
        if (isSystemAdmin(currentUser)) {
            return currentUser;
        }
        String role = groupMembershipMapper.selectActiveMembershipRole(currentUser.userId(), requireGroupId(groupId));
        if (role == null && isPublicGroup(groupId)) {
            return currentUser;
        }
        if (role == null) {
            throw new BusinessException(NON_MEMBER_MESSAGE);
        }
        return currentUser;
    }

    /** 要求当前用户为目标群组 OWNER（或系统管理员），否则抛出异常，返回当前用户 */
    public CurrentUserService.CurrentUser requireGroupOwner(Long groupId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        // 系统管理员自动拥有群组 OWNER 权限
        if (isSystemAdmin(currentUser)) {
            return currentUser;
        }
        String role = groupMembershipMapper.selectActiveMembershipRole(currentUser.userId(), requireGroupId(groupId));
        if (role == null) {
            throw new BusinessException(NON_MEMBER_MESSAGE);
        }
        if (!GroupRole.OWNER.name().equals(role)) {
            throw new BusinessException(NON_OWNER_MESSAGE);
        }
        return currentUser;
    }

    /** 要求当前用户可在目标群组上传文档（OWNER、ADMIN 或系统管理员），否则抛出异常，返回当前用户 */
    public CurrentUserService.CurrentUser requireGroupUploader(Long groupId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        // 系统管理员自动通过
        if (isSystemAdmin(currentUser)) {
            return currentUser;
        }
        String role = groupMembershipMapper.selectActiveMembershipRole(currentUser.userId(), requireGroupId(groupId));
        if (role == null) {
            throw new BusinessException(NON_MEMBER_MESSAGE);
        }
        if (GroupRole.OWNER.name().equals(role) || GroupRole.ADMIN.name().equals(role)) {
            return currentUser;
        }
        throw new BusinessException("当前用户无权上传文档");
    }

    /** 判断当前用户是否为目标群组 OWNER（或系统管理员），不抛异常，仅返回布尔 */
    public boolean isGroupOwner(Long groupId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        if (isSystemAdmin(currentUser)) {
            return true;
        }
        String role = groupMembershipMapper.selectActiveMembershipRole(currentUser.userId(), requireGroupId(groupId));
        return GroupRole.OWNER.name().equals(role);
    }

    /** 判断指定用户是否为目标群组的活跃成员（不抛异常，仅返回布尔） */
    public boolean isMember(Long groupId, Long userId) {
        if (groupId == null || groupId <= 0 || userId == null || userId <= 0) {
            return false;
        }
        String role = groupMembershipMapper.selectActiveMembershipRole(userId, groupId);
        if (role == null && isPublicGroup(groupId)) {
            return true;
        }
        return role != null;
    }

    /** 判断群组是否为公开文档区（全员可读） */
    public boolean isPublicGroup(Long groupId) {
        if (groupId == null || groupId <= 0) {
            return false;
        }
        return Boolean.TRUE.equals(groupMembershipMapper.selectPublicFlag(groupId));
    }

    /** 判断是否为系统管理员 */
    private boolean isSystemAdmin(CurrentUserService.CurrentUser currentUser) {
        return com.lili.rag.common.enums.SystemRole.ADMIN == currentUser.systemRole();
    }

    /** 创建待处理的邀请（由其他服务内部调用，调用方需确保已通过权限校验） */
    @Transactional
    public void createPendingInvitation(Long groupId, Long inviteeUserId) {
        Long requiredGroupId = requireGroupId(groupId);
        Long requiredInviteeUserId = requireUserId(inviteeUserId);
        CurrentUserService.CurrentUser currentUser = requireGroupOwner(requiredGroupId);
        rejectDuplicateInvitationTarget(requiredGroupId, requiredInviteeUserId);
        groupMembershipMapper.insertPendingInvitation(
                requiredGroupId,
                currentUser.userId(),
                requiredInviteeUserId,
                GroupRole.MEMBER.name(),
                GroupInvitationStatus.PENDING.name()
        );
        log.info("创建待处理邀请: groupId={}, inviterUserId={}, inviteeUserId={}", requiredGroupId, currentUser.userId(), requiredInviteeUserId);
    }

    private void rejectDuplicateInvitationTarget(Long groupId, Long inviteeUserId) {
        if (hasRows(groupMembershipMapper.countMembershipByGroupIdAndUserId(groupId, inviteeUserId))) {
            throw new BusinessException(EXISTING_MEMBER_MESSAGE);
        }
        if (hasRows(groupMembershipMapper.countPendingInvitation(groupId, inviteeUserId))) {
            throw new BusinessException(EXISTING_PENDING_INVITATION_MESSAGE);
        }
    }

    private Long requireGroupId(Long groupId) {
        if (groupId == null || groupId <= 0) {
            throw new BusinessException("groupId 非法");
        }
        return groupId;
    }

    private Long requireUserId(Long userId) {
        if (userId == null || userId <= 0) {
            throw new BusinessException("被邀请用户非法");
        }
        return userId;
    }

    private boolean hasRows(Long count) {
        return count != null && count > 0;
    }

    private List<VisibleGroup> toVisibleGroups(List<Map<String, Object>> rows) {
        return rows.stream().map(this::toVisibleGroup).toList();
    }

    private List<PendingInvitationItem> toPendingInvitations(List<Map<String, Object>> rows) {
        return rows.stream().map(this::toPendingInvitationItem).toList();
    }


    private VisibleGroup toVisibleGroup(Map<String, Object> row) {
        Number groupId = (Number) row.get("groupId");
        Number pendingRequestCount = (Number) row.get("pendingRequestCount");
        Number memberCount = (Number) row.get("memberCount");
        Number documentCount = (Number) row.get("documentCount");
        Object isPublic = row.get("isPublic");
        return new VisibleGroup(
                groupId.longValue(),
                String.valueOf(row.get("groupCode")),
                String.valueOf(row.get("groupName")),
                row.get("description") == null ? "" : String.valueOf(row.get("description")),
                pendingRequestCount == null ? 0L : pendingRequestCount.longValue(),
                String.valueOf(row.get("createdAt")),
                row.get("role") == null ? GroupRole.MEMBER.name() : String.valueOf(row.get("role")),
                memberCount == null ? 0L : memberCount.longValue(),
                documentCount == null ? 0L : documentCount.longValue(),
                isPublic == null ? false : Boolean.parseBoolean(String.valueOf(isPublic))
        );
    }

    private PendingInvitationItem toPendingInvitationItem(Map<String, Object> row) {
        Number invitationId = (Number) row.get("invitationId");
        Number groupId = (Number) row.get("groupId");
        Number inviterUserId = (Number) row.get("inviterUserId");

        return new PendingInvitationItem(
                invitationId.longValue(),
                groupId.longValue(),
                String.valueOf(row.get("groupCode")),
                String.valueOf(row.get("groupName")),
                row.get("description") == null ? "" : String.valueOf(row.get("description")),
                String.valueOf(row.get("createdAt")),
                inviterUserId.longValue(),
                String.valueOf(row.get("inviterDisplayName")),
                String.valueOf(row.get("status"))
        );
    }

    private Long toLong(Object value) {
        return ((Number) value).longValue();
    }

    /** 群组查询结果，包含拥有的群组、加入的群组和待处理邀请 */
    public record GroupQueryResult(
            /** 拥有的群组列表 */
            List<VisibleGroup> ownedGroups,
            /** 加入的群组列表（不含已拥有的） */
            List<VisibleGroup> joinedGroups,
            /** 待处理的邀请列表 */
            List<PendingInvitationItem> pendingInvitations
    ) {
    }

    public record VisibleGroup(
            /** 群组 ID */
            Long groupId,
            /** 群组编码 */
            String groupCode,
            /** 群组名称 */
            String groupName,
            /** 群组描述 */
            String description,
            /** 待处理的申请数量 */
            Long pendingRequestCount,
            /** 创建时间 */
            String createdAt,
            /** 当前用户在该群组中的角色：OWNER / ADMIN / MEMBER */
            String role,
            /** 群组成员总数（含所有者） */
            Long memberCount,
            /** 群组中文档总数（不含软删除） */
            Long documentCount,
            /** 是否公开文档区 */
            Boolean isPublic
    ) {
    }

    /** 待处理邀请信息 */
    public record PendingInvitationItem(
            Long invitationId,
            Long groupId,
            String groupCode,
            String groupName,
            String description,
            String createdAt,
            Long inviterUserId,
            String inviterDisplayName,
            String status
    ) {
    }
}
