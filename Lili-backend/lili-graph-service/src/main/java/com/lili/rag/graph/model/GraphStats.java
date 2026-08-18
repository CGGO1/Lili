package com.lili.rag.graph.model;

import java.util.Map;

/** 图谱统计概览 */
public record GraphStats(
        long nodeCount,
        long relationCount,
        Map<String, Long> nodeTypes,
        Map<String, Long> relationTypes
) {
}
