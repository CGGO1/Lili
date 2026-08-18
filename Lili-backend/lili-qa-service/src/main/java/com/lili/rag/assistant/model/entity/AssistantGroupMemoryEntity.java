package com.lili.rag.assistant.model.entity;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 群组长期记忆实体。
 * <p>对应表 {@code assistant_group_memories}，按知识库组沉淀组内反复出现的
 * 领域事实、决策与约束（L2 场景知识），组内所有用户共享。</p>
 * <p>与 {@link AssistantUserMemoryEntity} 的区别：本实体以 {@code group_id} 维度存储。</p>
 */
@Data
public class AssistantGroupMemoryEntity {

    /** 记忆条目主键 */
    private Long id;
    /** 所属知识库组 ID */
    private Long groupId;
    /** 类别：FACT | PREFERENCE | CONSTRAINT | WORK_CONTEXT */
    private String category;
    /** 单条记忆内容（一句话，客观陈述） */
    private String content;
    /** 置信度 0~1，LLM 提取时给出，回召确认后提升 */
    private BigDecimal confidence;
    /** 来源会话 ID，便于回溯纠错 */
    private Long sourceSessionId;
    /** 条目版本，同一内容重复确认时递增 */
    private Long version;
    /** 最近一次被召回确认的时间（用于老化排序） */
    private LocalDateTime lastReinforcedAt;
    /** 创建时间 */
    private LocalDateTime createdAt;
    /** 更新时间 */
    private LocalDateTime updatedAt;
    /** 软删除标记 */
    private Boolean deleted;

}
