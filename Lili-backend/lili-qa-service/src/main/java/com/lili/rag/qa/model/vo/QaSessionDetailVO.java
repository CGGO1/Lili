package com.lili.rag.qa.model.vo;

import java.time.LocalDateTime;

/** QA 会话详情 VO。 */
public record QaSessionDetailVO(
        Long id,
        String title,
        String status,
        Long groupId,
        LocalDateTime lastMessageAt,
        LocalDateTime createdAt
) {
}
