package com.lili.rag.api.group;

import com.lili.rag.api.client.IdentityGroupClient;
import com.lili.rag.api.dto.GroupAccessDTO;
import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.enums.GroupRole;
import com.lili.rag.common.enums.SystemRole;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.group.model.vo.GroupMemberResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 群组权限网关。
 * <p>
 * 单体时代 knowledge / qa 直接注入 identity 的 {@code GroupMembershipService}，
 * 拆分后跨服务不能再共享 Mapper。本类保持与原服务一致的方法语义，
 * 内部改由 {@link IdentityGroupClient} 远程调用 identity-service 的
 * {@code /internal/groups/**} 契约完成判定。
 * </p>
 * <h3>权限语义（与单体保持一致）</h3>
 * <ul>
 *   <li>系统管理员（{@link SystemRole#ADMIN}）无条件通过所有群组校验，且不发起远程调用；</li>
 *   <li>普通用户必须是群组的有效成员才可读；</li>
 *   <li>identity 不可用时由 {@code IdentityGroupClientFallback} 返回
 *       {@link GroupAccessDTO#denied()}，即<b>拒绝而非放行</b>，保证降级时不出现越权。</li>
 * </ul>
 */
@Slf4j
@Component
public class GroupAccessGateway {

    private static final String NON_MEMBER_MESSAGE = "当前用户不是目标群组成员";
    private static final String NON_OWNER_MESSAGE = "当前用户不是目标群组 OWNER";

    private final IdentityGroupClient identityGroupClient;
    private final CurrentUserService currentUserService;

    public GroupAccessGateway(IdentityGroupClient identityGroupClient,
                              CurrentUserService currentUserService) {
        this.identityGroupClient = identityGroupClient;
        this.currentUserService = currentUserService;
    }

    /** 要求当前用户可读目标群组（成员或系统管理员），否则抛出异常，返回当前用户 */
    public CurrentUserService.CurrentUser requireGroupReadable(Long groupId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        if (isSystemAdmin(currentUser)) {
            return currentUser;
        }
        GroupAccessDTO access = loadAccess(groupId, currentUser.userId());
        if (!access.isMember()) {
            throw new BusinessException(NON_MEMBER_MESSAGE);
        }
        return currentUser;
    }

    /** 要求当前用户为目标群组成员，语义等同 {@link #requireGroupReadable(Long)} */
    public CurrentUserService.CurrentUser requireCurrentUserMember(Long groupId) {
        return requireGroupReadable(groupId);
    }

    /** 要求当前用户为目标群组 OWNER（或系统管理员），否则抛出异常，返回当前用户 */
    public CurrentUserService.CurrentUser requireGroupOwner(Long groupId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        if (isSystemAdmin(currentUser)) {
            return currentUser;
        }
        GroupAccessDTO access = loadAccess(groupId, currentUser.userId());
        if (!access.isMember()) {
            throw new BusinessException(NON_MEMBER_MESSAGE);
        }
        if (!access.isOwner()) {
            throw new BusinessException(NON_OWNER_MESSAGE);
        }
        return currentUser;
    }

    /** 要求当前用户可在目标群组上传文档（OWNER / ADMIN / 系统管理员），否则抛出异常 */
    public CurrentUserService.CurrentUser requireGroupUploader(Long groupId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        if (isSystemAdmin(currentUser)) {
            return currentUser;
        }
        GroupAccessDTO access = loadAccess(groupId, currentUser.userId());
        if (!access.isMember()) {
            throw new BusinessException(NON_MEMBER_MESSAGE);
        }
        if (!access.isPublicGroup()) {
            // 普通群组：任何成员均可上传（与既有行为一致）
            return currentUser;
        }
        if (access.isUploader() || access.isOwner()) {
            return currentUser;
        }
        throw new BusinessException("公共文档区仅管理员可上传/管理文档");
    }

    /** 判断指定群组是否为公开文档区（全员可读），按指定用户身份查询访问视图 */
    public boolean isPublicGroup(Long groupId, Long userId) {
        if (groupId == null || groupId <= 0 || userId == null || userId <= 0) {
            return false;
        }
        return loadAccess(groupId, userId).isPublicGroup();
    }

    /** 判断当前用户是否为目标群组 OWNER（或系统管理员），不抛异常 */
    public boolean isGroupOwner(Long groupId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        if (isSystemAdmin(currentUser)) {
            return true;
        }
        return loadAccess(groupId, currentUser.userId()).isOwner();
    }

    /** 判断指定用户是否为目标群组的活跃成员，不抛异常 */
    public boolean isMember(Long groupId, Long userId) {
        if (groupId == null || groupId <= 0 || userId == null || userId <= 0) {
            return false;
        }
        return loadAccess(groupId, userId).isMember();
    }

    /** 读取指定用户在群组内的角色字面量，非成员返回 {@code null} */
    public String findRole(Long groupId, Long userId) {
        if (groupId == null || groupId <= 0 || userId == null || userId <= 0) {
            return null;
        }
        GroupAccessDTO access = loadAccess(groupId, userId);
        return access.isMember() ? access.getRole() : null;
    }

    /** 判断指定用户在群组内是否具备管理级角色（OWNER / ADMIN） */
    public boolean isGroupManager(Long groupId, Long userId) {
        String role = findRole(groupId, userId);
        return GroupRole.OWNER.name().equals(role) || GroupRole.ADMIN.name().equals(role);
    }

    /**
     * 读取群组成员列表。
     * <p>identity 不可用时降级为空列表——批量授权类操作宁可少授权，也不能误授权。</p>
     */
    public List<GroupMemberResponse> listMembers(Long groupId) {
        if (groupId == null || groupId <= 0) {
            return List.of();
        }
        List<GroupMemberResponse> members = identityGroupClient.listMembers(groupId);
        return members == null ? List.of() : members;
    }

    /** 统一的远程权限读取入口，做参数校验并保证永不返回 null */
    private GroupAccessDTO loadAccess(Long groupId, Long userId) {
        if (groupId == null || groupId <= 0) {
            throw new BusinessException("groupId 非法");
        }
        GroupAccessDTO access = identityGroupClient.getAccess(groupId, userId);
        return access == null ? GroupAccessDTO.denied() : access;
    }

    private boolean isSystemAdmin(CurrentUserService.CurrentUser currentUser) {
        return SystemRole.ADMIN == currentUser.systemRole();
    }
}
