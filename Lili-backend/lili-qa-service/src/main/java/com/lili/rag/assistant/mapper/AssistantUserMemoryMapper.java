package com.lili.rag.assistant.mapper;

import com.lili.rag.assistant.model.entity.AssistantUserMemoryEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
/**
 * 用户长期记忆数据访问接口。
 * <p>提供 L3 用户画像记忆的查询与幂等写入（{@code ON CONFLICT} 内容级去重）。</p>
 */
@Mapper
public interface AssistantUserMemoryMapper {

    /**
     * 查询指定用户的全部有效记忆条目，按置信度和最近确认时间降序排列。
     *
     * @param userId 用户 ID，不能为空
     * @return 有效记忆条目列表，无则返回空列表
     */
    List<AssistantUserMemoryEntity> selectActiveByUserId(@Param("userId") Long userId);

    /**
     * 幂等写入记忆条目。
     * <p>以 {@code (user_id, content)} 为唯一键：新内容走 INSERT；
     * 已存在内容命中冲突分支，递增版本并刷新确认时间与置信度。</p>
     *
     * @param entity 记忆条目实体，不能为 null
     * @return 受影响的行数
     */
    int upsertOnConflict(AssistantUserMemoryEntity entity);

    /**
     * 软删除指定记忆条目（校验归属，供用户在自己的记忆管理页删除）。
     *
     * @param id     记忆条目主键
     * @param userId 用户 ID，校验归属
     * @return 被标记删除的记录数，非本人条目返回 0
     */
    int softDeleteByIdAndUserId(@Param("id") Long id, @Param("userId") Long userId);

    /**
     * 批量刷新记忆条目的最近确认时间（召回确认强化信号）。
     *
     * @param ids 记忆条目主键列表
     * @return 被刷新的记录数
     */
    int reinforceByIds(@Param("ids") List<Long> ids);

}
