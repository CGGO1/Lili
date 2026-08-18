package com.lili.rag.assistant.model.entity;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 用户长期记忆实体。
 * <p>对应表 {@code assistant_user_memories}，按用户沉淀跨会话可复用的
 * 稳定事实、偏好、业务约束与工作背景（L3 用户画像，借鉴 PersonaMem 条目化设计）。</p>
 * <p>与 {@link AssistantSessionContextEntity} 的区别：后者是单会话短期记忆，
 * 本实体以 {@code user_id} 维度存储，所有会话共享。</p>
 */
@Data
public class AssistantUserMemoryEntity {

    /** 记忆条目主键 */
    private Long id;
    /** 所属用户 ID */
    private Long userId;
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
