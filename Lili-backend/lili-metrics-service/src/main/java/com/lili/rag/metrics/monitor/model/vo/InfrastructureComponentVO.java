package com.lili.rag.metrics.monitor.model.vo;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 单个中间件/基础设施组件的运行状态快照。
 */
public record InfrastructureComponentVO(
        /** 稳定标识，如 postgresql / milvus / redis */
        String key,
        /** 展示名，如 PostgreSQL 业务主库 */
        String name,
        /** 分类：database / vector / cache / search / mq / registry / inference / object-storage */
        String category,
        /** 访问端点，如 localhost:5432 */
        String endpoint,
        /** UP / DOWN / DEGRADED */
        String status,
        /** 探活耗时（毫秒） */
        Long latencyMs,
        /** 关键指标（如节点数、消息积压、模型名等），无则为空 */
        Map<String, Object> metrics,
        /** 异常/提示信息 */
        String message
) {
    public static Builder builder(String key, String name, String category, String endpoint) {
        return new Builder(key, name, category, endpoint);
    }

    public static class Builder {
        private final String key;
        private final String name;
        private final String category;
        private final String endpoint;
        private String status = "UP";
        private Long latencyMs;
        private final Map<String, Object> metrics = new LinkedHashMap<>();
        private String message;

        Builder(String key, String name, String category, String endpoint) {
            this.key = key;
            this.name = name;
            this.category = category;
            this.endpoint = endpoint;
        }

        public Builder status(String s) { this.status = s; return this; }
        public Builder latencyMs(Long l) { this.latencyMs = l; return this; }
        public Builder metric(String k, Object v) { this.metrics.put(k, v); return this; }
        public Builder message(String m) { this.message = m; return this; }

        public InfrastructureComponentVO build() {
            return new InfrastructureComponentVO(key, name, category, endpoint,
                    status, latencyMs, metrics, message);
        }
    }
}
