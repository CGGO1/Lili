package com.lili.rag.group.controller;

import com.lili.rag.api.client.IdentityGroupClient;
import com.lili.rag.api.dto.GroupAccessDTO;
import com.lili.rag.common.enums.GroupRole;
import com.lili.rag.group.mapper.GroupMembershipMapper;
import com.lili.rag.group.model.vo.GroupMemberResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * {@link IdentityGroupClient} 的服务端实现。
 *
 * <h3>为什么直接 implements 契约接口</h3>
 * <p>
 * 契约接口上已经带了 {@code @GetMapping} 等映射注解，实现类只需补一个
 * {@code @RequestMapping} 前缀即可复用全部路径与参数绑定，
 * 这样契约一改，客户端与服务端会同时编译报错，杜绝两边悄悄漂移。
 * </p>
 *
 * <h3>安全边界</h3>
 * <p>
 * {@code /internal/**} 不经网关暴露（网关路由白名单只放行 {@code /api/**}），
 * 仅供集群内部服务间调用。这里刻意<b>不读取当前登录用户</b>，
 * 而是由调用方显式传 userId —— 权限结论由 identity 计算，调用方无权自称身份。
 * </p>
 */
@Slf4j
@RestController
@RequestMapping("/internal/groups")
public class InternalGroupController implements IdentityGroupClient {

    private final GroupMembershipMapper groupMembershipMapper;

    public InternalGroupController(GroupMembershipMapper groupMembershipMapper) {
        this.groupMembershipMapper = groupMembershipMapper;
    }

    /**
     * 一次性返回用户对群组的完整权限视图。
     * <p>
     * {@code selectActiveMembershipRole} 的 SQL 已内联 {@code groups.status = 'ACTIVE'} 判定，
     * 因此 role 非空即意味着「群组有效 且 用户是成员」，无需二次查询。
     * </p>
     */
    @Override
    public GroupAccessDTO getAccess(Long groupId, Long userId) {
        if (groupId == null || groupId <= 0 || userId == null || userId <= 0) {
            return GroupAccessDTO.denied();
        }
        boolean publicGroup = Boolean.TRUE.equals(groupMembershipMapper.selectPublicFlag(groupId));
        String role = groupMembershipMapper.selectActiveMembershipRole(userId, groupId);
        if (role == null) {
            // 公开文档区：全员可读，但非管理员不可上传/管理
            if (publicGroup) {
                return GroupAccessDTO.publicView(isActive(groupId), false, false, null);
            }
            // 区分「群组无效」与「非成员」：前者 groupActive=false，便于调用方给出准确提示
            boolean groupActive = isActive(groupId);
            GroupAccessDTO denied = GroupAccessDTO.denied();
            denied.setGroupActive(groupActive);
            return denied;
        }
        boolean owner = GroupRole.OWNER.name().equals(role);
        boolean uploader = owner || GroupRole.ADMIN.name().equals(role);
        return new GroupAccessDTO(true, true, owner, uploader, role, publicGroup);
    }

    /** 群组成员列表；群组不存在时 Mapper 返回空列表 */
    @Override
    public List<GroupMemberResponse> listMembers(Long groupId) {
        if (groupId == null || groupId <= 0) {
            return List.of();
        }
        List<GroupMemberResponse> members = groupMembershipMapper.selectMembersByGroupId(groupId);
        return members == null ? List.of() : members;
    }

    /** 群组是否存在且处于 ACTIVE 状态 */
    @Override
    public Boolean isActive(Long groupId) {
        if (groupId == null || groupId <= 0) {
            return false;
        }
        Long count = groupMembershipMapper.countActiveGroupById(groupId);
        return count != null && count > 0;
    }
}
