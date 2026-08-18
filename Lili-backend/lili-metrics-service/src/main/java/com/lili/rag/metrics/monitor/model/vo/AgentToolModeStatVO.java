package com.lili.rag.metrics.monitor.model.vo;

import lombok.Data;

/**
 * Agent 调用按工具模式分组统计。
 */
@Data
public class AgentToolModeStatVO {
    private String toolMode;
    private Long calls;
    private Long successCalls;
    private Double avgLatencyMs;
    private Long totalToolCalls;
}
