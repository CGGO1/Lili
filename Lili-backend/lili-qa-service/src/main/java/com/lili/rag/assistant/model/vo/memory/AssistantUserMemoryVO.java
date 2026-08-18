package com.lili.rag.assistant.model.vo.memory;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 用户长期记忆视图对象。
 * <p>用于记忆管理页展示用户沉淀的长期记忆条目。</p>
 *
 * @param id                记忆条目主键
 * @param category          类别（FACT | PREFERENCE | CONSTRAINT | WORK_CONTEXT）
 * @param content           记忆内容
 * @param confidence        置信度 0~1
 * @param version           条目版本（同一内容重复确认递增）
 * @param lastReinforcedAt  最近一次被召回确认的时间
 * @param createdAt         创建时间
 * @param sourceSessionId   来源会话 ID
 */
public record AssistantUserMemoryVO(
        Long id,
        String category,
        String content,
        BigDecimal confidence,
        Long version,
        LocalDateTime lastReinforcedAt,
        LocalDateTime createdAt,
        Long sourceSessionId
) {
}
