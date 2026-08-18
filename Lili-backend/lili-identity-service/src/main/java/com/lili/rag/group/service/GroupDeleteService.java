package com.lili.rag.group.service;

import com.lili.rag.api.client.KnowledgeDocumentClient;
import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.group.mapper.GroupJoinRequestMapper;
import com.lili.rag.group.mapper.GroupMembershipMapper;
import com.lili.rag.group.mq.GroupEventPublisher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 群组彻底删除服务。
 *
 * <h3>拆分前后的差异</h3>
 * <p>
 * 单体时代本服务在<b>单个事务</b>内直接操作了 chat / qa / assistant / document /
 * ingestion / metrics 六个模块共 14 个 Mapper，外加向量库、ES 索引与对象存储。
 * 这是整个代码库耦合最重的一处：identity 必须知道每个下游表的物理结构与清理顺序，
 * 任何一个下游加表都要回来改这里。
 * </p>
 * <p>
 * 拆分后职责收缩为三件事：
 * </p>
 * <ol>
 *   <li><b>裁决</b>——校验操作人是群主、群内仅剩本人、且 knowledge 侧无活跃文档；</li>
 *   <li><b>删自己名下的数据</b>——邀请、加入申请、成员关系、群组记录；</li>
 *   <li><b>广播</b>——提交后发 {@code GroupDeletedMessage}，各服务幂等清理自己的数据。</li>
 * </ol>
 *
 * <h3>一致性取舍</h3>
 * <p>
 * 这是最终一致而非强一致：群组记录消失的瞬间，下游的文档切片、聊天记录可能还在。
 * 但由于删除的前置条件已经要求「群内无活跃文档、仅剩群主一人」，
 * 残留窗口内不存在可访问这些数据的用户，业务上不可见。
 * </p>
 */
@Slf4j
@Service
public class GroupDeleteService {

    private final GroupMembershipMapper groupMembershipMapper;
    private final GroupJoinRequestMapper groupJoinRequestMapper;
    private final GroupMembershipService groupMembershipService;
    private final KnowledgeDocumentClient knowledgeDocumentClient;
    private final GroupEventPublisher groupEventPublisher;

    public GroupDeleteService(
            GroupMembershipMapper groupMembershipMapper,
            GroupJoinRequestMapper groupJoinRequestMapper,
            GroupMembershipService groupMembershipService,
            KnowledgeDocumentClient knowledgeDocumentClient,
            GroupEventPublisher groupEventPublisher
    ) {
        this.groupMembershipMapper = groupMembershipMapper;
        this.groupJoinRequestMapper = groupJoinRequestMapper;
        this.groupMembershipService = groupMembershipService;
        this.knowledgeDocumentClient = knowledgeDocumentClient;
        this.groupEventPublisher = groupEventPublisher;
    }

    /**
     * 彻底删除指定群组及其所有关联数据。
     *
     * <p>前置校验（任何一项不满足均抛 {@link BusinessException}）：
     * <ol>
     *   <li>当前用户必须是该群组 OWNER（或系统管理员）；</li>
     *   <li>群组成员总数必须恰好为 1（即仅群主本人）；</li>
     *   <li>knowledge-service 报告群组内无任何未删除文档，
     *       且该结论必须是<b>确定的</b>——服务不可用导致的「不确定」同样拒绝删除。</li>
     * </ol>
     *
     * @param groupId 待删除的群组 ID
     */
    @Transactional
    public void deleteGroup(Long groupId) {
        CurrentUserService.CurrentUser currentUser = groupMembershipService.requireGroupOwner(groupId);
        Long requiredGroupId = requirePositiveId(groupId, "groupId 非法");

        if (groupMembershipService.isPublicGroup(requiredGroupId)) {
            throw new BusinessException("公共文档区为系统内置区域，不可删除");
        }

        long memberCount = groupMembershipMapper.countMembersByGroupId(requiredGroupId);
        if (memberCount != 1) {
            throw new BusinessException("该群组仍包含其他成员，无法删除（仅当群组内只有你本人时可删除）");
        }

        Long activeDocCount = knowledgeDocumentClient.countActiveDocuments(requiredGroupId);
        if (activeDocCount == null || activeDocCount < 0) {
            // Fallback 返回 -1：knowledge 不可用，无法确认文档是否清空。
            // 宁可让用户稍后重试，也不能在看不见文档的情况下删库。
            throw new BusinessException("文档服务暂不可用，无法确认群组内是否还有文档，请稍后重试");
        }
        if (activeDocCount > 0) {
            throw new BusinessException("该群组仍包含文档，无法删除（请先移除全部文档）");
        }

        log.info("开始删除群组: groupId={}, operatorUserId={}", requiredGroupId, currentUser.userId());

        // identity 只清自己名下的表：邀请、加入申请、成员关系、群组记录。
        // 其余六个域的数据由各服务消费 GroupDeletedMessage 后自行清理。
        groupMembershipMapper.deleteInvitationsByGroupId(requiredGroupId);
        groupJoinRequestMapper.deleteByGroupId(requiredGroupId);
        groupMembershipMapper.deleteMembershipsByGroupId(requiredGroupId);
        groupMembershipMapper.deleteGroup(requiredGroupId);

        groupEventPublisher.publishGroupDeleted(requiredGroupId, currentUser.userId());

        log.info("群组主数据已删除，附属数据清理已异步广播: groupId={}, operatorUserId={}",
                requiredGroupId, currentUser.userId());
    }

    private Long requirePositiveId(Long id, String message) {
        if (id == null || id <= 0) {
            throw new BusinessException(message);
        }
        return id;
    }
}
