package com.lili.rag.group.mapper;

import com.lili.rag.group.model.entity.Group;
import com.lili.rag.group.model.entity.GroupInvitation;
import com.lili.rag.group.model.vo.GroupMemberResponse;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * 群组成员关系 Mapper，提供群组成员、邀请相关的数据库操作。
 */
@Mapper
public interface GroupMembershipMapper extends BaseMapper<Group> {

    /** 查询所有活跃群组（供系统管理员使用） */
    List<Map<String, Object>> selectAllGroups();

    /** 查询用户拥有的活跃群组 */
    List<Map<String, Object>> selectOwnedGroupsByUserId(@Param("userId") Long userId);

    /** 查询用户加入的活跃群组（不含 OWNER） */
    List<Map<String, Object>> selectJoinedGroupsByUserId(@Param("userId") Long userId);

    /** 查询当前用户未加入的公开文档区群组（全员可见，用于追加到「已加入/可见」列表） */
    List<Map<String, Object>> selectPublicGroupsByUserId(@Param("userId") Long userId);

    /** 查询群组是否为公开文档区（仅 ACTIVE 群组返回 true） */
    Boolean selectPublicFlag(@Param("groupId") Long groupId);

    /** 查询用户待处理的邀请，包含邀请人显示名称 */
    List<Map<String, Object>> selectPendingInvitationsByInviteeUserId(@Param("inviteeUserId") Long inviteeUserId);

    /** 查询用户在指定群组中的活跃成员角色，非成员时返回 null */
    String selectActiveMembershipRole(@Param("userId") Long userId, @Param("groupId") Long groupId);

    /** 统计用户在指定群组中的活跃成员数量 */
    Long countActiveMembership(@Param("userId") Long userId, @Param("groupId") Long groupId);

    /** 统计指定群组中指定用户的成员记录数 */
    Long countMembershipByGroupIdAndUserId(@Param("groupId") Long groupId, @Param("userId") Long userId);

    /** 统计指定群组中对指定用户的待处理邀请数 */
    Long countPendingInvitation(@Param("groupId") Long groupId, @Param("inviteeUserId") Long inviteeUserId);

    /** 统计指定用户 ID 对应的用户数量（用于校验用户是否存在） */
    Long countUserById(@Param("userId") Long userId);

    /** 插入群组并返回自增主键 */
    Long insertGroupReturningId(@Param("groupCode") String groupCode, @Param("groupName") String groupName, @Param("description") String description, @Param("ownerUserId") Long ownerUserId, @Param("status") String status);

    /** 插入成员关系记录 */
    int insertMembership(@Param("groupId") Long groupId, @Param("userId") Long userId, @Param("role") String role);

    /** 插入待处理邀请记录 */
    int insertPendingInvitation(@Param("groupId") Long groupId, @Param("inviterUserId") Long inviterUserId, @Param("inviteeUserId") Long inviteeUserId, @Param("role") String role, @Param("status") String status);

    /** 插入待处理邀请并返回自增主键 */
    Long insertPendingInvitationReturningId(@Param("groupId") Long groupId, @Param("inviterUserId") Long inviterUserId, @Param("inviteeUserId") Long inviteeUserId, @Param("role") String role, @Param("status") String status);

    /** 根据 ID 查询邀请记录 */
    GroupInvitation selectInvitationById(@Param("invitationId") Long invitationId);

    /** 更新邀请状态（乐观锁：仅当当前状态匹配 fromStatus 时才更新） */
    int updateInvitationStatus(@Param("invitationId") Long invitationId, @Param("fromStatus") String fromStatus, @Param("toStatus") String toStatus);

    /** 查询指定群组的成员列表 */
    List<GroupMemberResponse> selectMembersByGroupId(@Param("groupId") Long groupId);

    /** 查询全部活跃用户（公开文档区成员视图：全员可见，未加入者角色为 MEMBER） */
    List<GroupMemberResponse> selectAllActiveUsersAsMembers(@Param("groupId") Long groupId);

    /** 查询用户发出的邀请 */
    List<com.lili.rag.group.model.vo.MySentInvitationResponse> selectSentInvitationsByInviterUserId(@Param("inviterUserId") Long inviterUserId);

    /** 删除成员关系记录 */
    int deleteMembership(@Param("groupId") Long groupId, @Param("userId") Long userId);

    /** 更新成员在群组中的角色 */
    int updateMembershipRole(@Param("groupId") Long groupId, @Param("userId") Long userId, @Param("role") String role);

    /** 统计指定群组的成员总数（含所有者） */
    Long countMembersByGroupId(@Param("groupId") Long groupId);

    /** 删除指定群组的全部邀请记录 */
    int deleteInvitationsByGroupId(@Param("groupId") Long groupId);

    /** 删除指定群组的全部成员关系记录 */
    int deleteMembershipsByGroupId(@Param("groupId") Long groupId);

    /** 删除群组记录本身 */
    int deleteGroup(@Param("groupId") Long groupId);

    /**
     * 判断群组是否存在且处于 ACTIVE 状态。
     * <p>
     * 供 {@code /internal/groups/{id}/active} 使用：下游服务在处理群组维度的数据前，
     * 需要一个<b>不依赖用户身份</b>的群组有效性判定，现有的
     * {@link #selectActiveMembershipRole} 无法覆盖该场景。
     * </p>
     *
     * @param groupId 群组 ID
     * @return 命中行数，1 表示有效
     */
    @org.apache.ibatis.annotations.Select(
            "SELECT COUNT(1) FROM groups WHERE id = #{groupId} AND status = 'ACTIVE'")
    Long countActiveGroupById(@Param("groupId") Long groupId);
}
