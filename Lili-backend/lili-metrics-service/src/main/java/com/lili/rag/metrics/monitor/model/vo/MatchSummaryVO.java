package com.lili.rag.metrics.monitor.model.vo;

import lombok.Data;

/**
 * 检索匹配度汇总（按时间窗口）。
 */
@Data
public class MatchSummaryVO {
    private Long totalRetrievals;
    private Long recallHitCount;
    private Double avgLatencyMs;
    private Double avgTopScore;
    private Double avgScore;
    private Long totalBothSource;
    private Long totalVectorSource;
    private Long totalKeywordSource;
}
