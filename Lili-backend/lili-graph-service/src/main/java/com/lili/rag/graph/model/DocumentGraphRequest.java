package com.lili.rag.graph.model;

/** 对指定文档生成图谱的请求 */
public record DocumentGraphRequest(Long docId, Long groupId) {
}
