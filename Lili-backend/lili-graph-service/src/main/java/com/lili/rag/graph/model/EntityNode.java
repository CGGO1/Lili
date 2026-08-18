package com.lili.rag.graph.model;

import java.util.Map;

/** 知识图谱实体（节点） */
public record EntityNode(
        String name,
        String type,
        String groupId,
        Map<String, Object> properties
) {
}
