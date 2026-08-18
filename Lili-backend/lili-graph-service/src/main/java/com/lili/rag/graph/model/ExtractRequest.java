package com.lili.rag.graph.model;

/** 从文本抽取实体/关系的请求 */
public record ExtractRequest(
        String text,
        String groupId,
        /** 可选：指定实体类型映射（关键词 -> 类型），留空走默认规则 */
        java.util.Map<String, String> typeHints
) {
}
