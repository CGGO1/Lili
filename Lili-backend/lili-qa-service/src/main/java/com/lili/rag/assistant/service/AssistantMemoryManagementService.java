package com.lili.rag.assistant.service;

import com.lili.rag.api.group.GroupAccessGateway;
import com.lili.rag.assistant.mapper.AssistantGroupMemoryMapper;
import com.lili.rag.assistant.mapper.AssistantUserMemoryMapper;
import com.lili.rag.assistant.memory.AssistantLongTermMemoryRecallService;
import com.lili.rag.assistant.model.entity.AssistantGroupMemoryEntity;
import com.lili.rag.assistant.model.entity.AssistantUserMemoryEntity;
import com.lili.rag.assistant.model.vo.memory.AssistantGroupMemoryVO;
import com.lili.rag.assistant.model.vo.memory.AssistantMemoryPageVO;
import com.lili.rag.assistant.model.vo.memory.AssistantUserMemoryVO;
import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.exception.BusinessException;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 助手长期记忆管理服务。
 * <p>面向记忆管理页，提供当前用户的长期记忆分页查询与删除能力，
 * 以及群组沉淀知识（L2 场景记忆）的查询与删除能力。</p>
 * <p>群组记忆删除需当前用户为群组 OWNER（或系统管理员），查询需为群组成员。</p>
 */
@Service
public class AssistantMemoryManagementService {

    /** 单页条数上限 */
    private static final int MAX_PAGE_SIZE = 200;

    private final AssistantUserMemoryMapper assistantUserMemoryMapper;
    private final AssistantGroupMemoryMapper assistantGroupMemoryMapper;
    private final AssistantLongTermMemoryRecallService assistantLongTermMemoryRecallService;
    private final GroupAccessGateway groupAccessGateway;
    private final CurrentUserService currentUserService;

    public AssistantMemoryManagementService(
            AssistantUserMemoryMapper assistantUserMemoryMapper,
            AssistantGroupMemoryMapper assistantGroupMemoryMapper,
            AssistantLongTermMemoryRecallService assistantLongTermMemoryRecallService,
            GroupAccessGateway groupAccessGateway,
            CurrentUserService currentUserService
    ) {
        this.assistantUserMemoryMapper = assistantUserMemoryMapper;
        this.assistantGroupMemoryMapper = assistantGroupMemoryMapper;
        this.assistantLongTermMemoryRecallService = assistantLongTermMemoryRecallService;
        this.groupAccessGateway = groupAccessGateway;
        this.currentUserService = currentUserService;
    }

    /**
     * 分页查询当前登录用户的全部有效长期记忆。
     *
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果（按置信度和最近确认时间降序）
     */
    public AssistantMemoryPageVO listCurrentUserMemories(int page, int size) {
        Long userId = requireUserId();
        List<AssistantUserMemoryEntity> all = assistantUserMemoryMapper.selectActiveByUserId(userId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        List<AssistantUserMemoryVO> items = all.stream()
                .skip((long) (safePage - 1) * safeSize)
                .limit(safeSize)
                .map(this::toUserVO)
                .toList();
        return new AssistantMemoryPageVO(items, all.size());
    }

    /**
     * 软删除当前用户的一条长期记忆，并失效对应召回缓存。
     *
     * @param id 记忆条目主键
     * @throws BusinessException 条目不存在或不属于当前用户
     */
    public void deleteMemory(Long id) {
        if (id == null || id <= 0) {
            throw new BusinessException("记忆条目 ID 非法");
        }
        Long userId = requireUserId();
        int affectedRows = assistantUserMemoryMapper.softDeleteByIdAndUserId(id, userId);
        if (affectedRows != 1) {
            throw new BusinessException("记忆条目不存在或无权删除");
        }
        assistantLongTermMemoryRecallService.invalidateUserCache(userId);
    }

    /**
     * 查询指定群组的沉淀知识（需为群组成员）。
     *
     * @param groupId 知识库组 ID
     * @return 群组记忆条目列表
     */
    public List<AssistantGroupMemoryVO> listGroupMemories(Long groupId) {
        if (groupId == null || groupId <= 0) {
            throw new BusinessException("groupId 非法");
        }
        groupAccessGateway.requireGroupReadable(groupId);
        return assistantGroupMemoryMapper.selectActiveByGroupId(groupId).stream()
                .map(this::toGroupVO)
                .toList();
    }

    /**
     * 软删除一条群组沉淀知识（需为群组 OWNER 或系统管理员），并失效对应召回缓存。
     *
     * @param id 记忆条目主键
     * @throws BusinessException 条目不存在或无管理权限
     */
    public void deleteGroupMemory(Long id) {
        if (id == null || id <= 0) {
            throw new BusinessException("记忆条目 ID 非法");
        }
        AssistantGroupMemoryEntity memory = assistantGroupMemoryMapper.selectById(id);
        if (memory == null) {
            throw new BusinessException("记忆条目不存在");
        }
        Long groupId = memory.getGroupId();
        groupAccessGateway.requireGroupOwner(groupId);
        int affectedRows = assistantGroupMemoryMapper.softDeleteById(id);
        if (affectedRows != 1) {
            throw new BusinessException("记忆条目不存在或已删除");
        }
        assistantLongTermMemoryRecallService.invalidateGroupCache(groupId);
    }

    private Long requireUserId() {
        return currentUserService.requireBusinessUser().userId();
    }

    private AssistantUserMemoryVO toUserVO(AssistantUserMemoryEntity entity) {
        return new AssistantUserMemoryVO(
                entity.getId(),
                entity.getCategory(),
                entity.getContent(),
                entity.getConfidence(),
                entity.getVersion(),
                entity.getLastReinforcedAt(),
                entity.getCreatedAt(),
                entity.getSourceSessionId()
        );
    }

    private AssistantGroupMemoryVO toGroupVO(AssistantGroupMemoryEntity entity) {
        return new AssistantGroupMemoryVO(
                entity.getId(),
                entity.getGroupId(),
                entity.getCategory(),
                entity.getContent(),
                entity.getConfidence(),
                entity.getVersion(),
                entity.getLastReinforcedAt(),
                entity.getCreatedAt(),
                entity.getSourceSessionId()
        );
    }
}
