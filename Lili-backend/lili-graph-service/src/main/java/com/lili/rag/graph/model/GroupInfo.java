package com.lili.rag.graph.model;

/** 分组概览：分组 ID + 该分组下的节点数 */
public record GroupInfo(String groupId, long nodeCount) {
}
