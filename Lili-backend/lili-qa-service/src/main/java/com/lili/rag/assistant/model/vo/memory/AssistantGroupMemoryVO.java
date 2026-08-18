package com.lili.rag.assistant.model.vo.memory;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 群组长期记忆视图对象。
 * <p>用于记忆管理页展示群组沉淀的场景知识。</p>
 *
 * @param id                记忆条目主键
 * @param groupId           所属知识库组 ID
 * @param category          类别（FACT | PREFERENCE | CONSTRAINT | WORK_CONTEXT）
 * @param content           记忆内容
 * @param confidence        置信度 0~1
 * @param version           条目版本（同一内容重复确认递增）
 * @param lastReinforcedAt  最近一次被召回确认的时间
 * @param createdAt         创建时间
 * @param sourceSessionId   来源会话 ID
 */
public record AssistantGroupMemoryVO(
        Long id,
        Long groupId,
        String category,
        String content,
        BigDecimal confidence,
        Long version,
        LocalDateTime lastReinforcedAt,
        LocalDateTime createdAt,
        Long sourceSessionId
) {
}
