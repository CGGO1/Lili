package com.lili.rag.graph.model;

import java.util.Map;

/** 知识图谱关系（边） */
public record Relation(
        String source,
        String target,
        String type,
        String groupId,
        Map<String, Object> properties
) {
}
