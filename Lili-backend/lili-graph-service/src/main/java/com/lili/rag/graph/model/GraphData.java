package com.lili.rag.graph.model;

import java.util.List;

/** 图谱可视化数据：节点 + 关系，供前端力导向图直接消费 */
public record GraphData(
        List<GraphNode> nodes,
        List<GraphLink> links
) {
    /**
     * 图谱节点。
     * @param id        节点唯一标识（取实体名）
     * @param name      显示名（实体名）
     * @param type      实体类型（人物/机构/地点/产品/概念/事件/时间）
     * @param groupId   所属协作小组 ID（字符串）
     * @param documentId 所属文档 ID（按文档隔离图谱；分组级汇总时为 null）
     * @param fileName  所属文档文件名（图谱按文件名命名）
     */
    public record GraphNode(String id, String name, String type, String groupId, Long documentId, String fileName) {}

    public record GraphLink(String source, String target, String type) {}
}
