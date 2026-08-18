package com.lili.rag.metrics.monitor.model.vo;

/**
 * 单个 Milvus collection 的向量监控快照。
 */
public record VectorCollectionVO(
        /** collection 名称 */
        String name,
        /** 实体（向量）总数 */
        Long entityCount,
        /** 向量维度，未知为 null */
        Integer dimension,
        /** 索引类型，未知为 null */
        String indexType,
        /** 索引状态，如 Finished / Unknown */
        String indexState,
        /** 描述信息 */
        String message
) {
}
