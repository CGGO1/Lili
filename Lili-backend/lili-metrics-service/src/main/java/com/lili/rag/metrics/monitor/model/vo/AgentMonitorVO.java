package com.lili.rag.metrics.monitor.model.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Agent 功能监控总览。
 * <p>聚合 agent_usage_records 的调用次数、成功率、耗时、工具调用与近期失败。</p>
 */
@Data
public class AgentMonitorVO {

    /** 总调用次数 */
    private Long totalCalls;
    /** 成功调用次数 */
    private Long successCalls;
    /** 失败调用次数 */
    private Long failedCalls;
    /** 成功率（百分比，保留 2 位小数） */
    private Double successRate;
    /** 平均耗时（毫秒） */
    private Double avgLatencyMs;
    /** 工具调用总次数 */
    private Long totalToolCalls;
    /** 平均每次调用的工具调用数 */
    private Double avgToolCallsPerCall;
    /** 按工具模式分组统计 */
    private List<ToolModeStat> byToolMode;
    /** 近期失败记录 */
    private List<RecentFailure> recentFailures;

    /** 按工具模式分组统计项 */
    public record ToolModeStat(
            String toolMode,
            Long calls,
            Double successRate,
            Double avgLatencyMs,
            Long totalToolCalls
    ) {
    }

    /** 近期失败记录项 */
    public record RecentFailure(
            String endpoint,
            String errorMessage,
            LocalDateTime occurredAt
    ) {
    }
}
