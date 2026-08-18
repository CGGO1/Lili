package com.lili.rag.metrics.monitor.model.vo;

import lombok.Data;

/**
 * Agent 调用汇总（按时间窗口）。
 */
@Data
public class AgentSummaryVO {
    private Long totalCalls;
    private Long successCalls;
    private Long failedCalls;
    private Double avgLatencyMs;
    private Long totalToolCalls;
}
