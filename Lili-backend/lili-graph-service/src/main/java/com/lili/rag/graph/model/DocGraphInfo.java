package com.lili.rag.graph.model;

/** 某协作小组下「已生成图谱的文档」概览 */
public record DocGraphInfo(
        Long documentId,
        String fileName,
        long nodeCount
) {
}
