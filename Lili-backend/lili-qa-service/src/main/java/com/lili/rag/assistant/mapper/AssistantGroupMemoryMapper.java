package com.lili.rag.assistant.mapper;

import com.lili.rag.assistant.model.entity.AssistantGroupMemoryEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 群组长期记忆数据访问接口。
 * <p>提供 L2 场景知识记忆的查询与幂等写入（{@code ON CONFLICT} 内容级去重）。</p>
 */
@Mapper
public interface AssistantGroupMemoryMapper {

    /**
     * 查询指定群组的全部有效记忆条目，按置信度和最近确认时间降序排列。
     *
     * @param groupId 知识库组 ID，不能为空
     * @return 有效记忆条目列表，无则返回空列表
     */
    List<AssistantGroupMemoryEntity> selectActiveByGroupId(@Param("groupId") Long groupId);

    /**
     * 幂等写入记忆条目。
     * <p>以 {@code (group_id, content)} 为唯一键：新内容走 INSERT；
     * 已存在内容命中冲突分支，递增版本并刷新确认时间与置信度。</p>
     *
     * @param entity 记忆条目实体，不能为 null
     * @return 受影响的行数
     */
    int upsertOnConflict(AssistantGroupMemoryEntity entity);

    /**
     * 软删除指定群组的全部记忆条目（群组解散时调用）。
     *
     * @param groupId 知识库组 ID，不能为空
     * @return 被标记删除的记录数
     */
    int softDeleteByGroupId(@Param("groupId") Long groupId);

    /**
     * 根据主键查询记忆条目（用于删除前确认归属群组）。
     *
     * @param id 记忆条目主键
     * @return 记忆条目实体，不存在返回 null
     */
    AssistantGroupMemoryEntity selectById(@Param("id") Long id);

    /**
     * 软删除单条群组记忆（群组管理级调用，权限由调用方校验）。
     *
     * @param id 记忆条目主键
     * @return 被标记删除的记录数
     */
    int softDeleteById(@Param("id") Long id);

    /**
     * 批量刷新记忆条目的最近确认时间（召回确认强化信号）。
     *
     * @param ids 记忆条目主键列表
     * @return 被刷新的记录数
     */
    int reinforceByIds(@Param("ids") List<Long> ids);

}
