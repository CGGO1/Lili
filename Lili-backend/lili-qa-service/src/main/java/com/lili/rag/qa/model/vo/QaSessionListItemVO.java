package com.lili.rag.qa.model.vo;

import java.time.LocalDateTime;

/** QA 会话列表项 VO。 */
public record QaSessionListItemVO(
        Long id,
        String title,
        Long groupId,
        LocalDateTime lastMessageAt
) {
}
