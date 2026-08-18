package com.lili.rag.metrics.monitor.model.vo;

import java.util.List;

/**
 * 监控中心总览：中间件健康 + 向量概况，一屏聚合。
 */
public record MonitorOverviewVO(
        int totalComponents,
        int upComponents,
        int downComponents,
        int collectionCount,
        long totalVectors,
        List<InfrastructureComponentVO> components,
        List<VectorCollectionVO> collections
) {
}
