package com.lili.rag.assistant.model.vo.memory;

import java.util.List;

/**
 * 用户长期记忆分页视图对象。
 *
 * @param items 当前页记忆条目
 * @param total 该用户记忆条目总数
 */
public record AssistantMemoryPageVO(
        List<AssistantUserMemoryVO> items,
        long total
) {
}
