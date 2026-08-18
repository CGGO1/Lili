package com.lili.rag.metrics.monitor.model.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 检索匹配度监控总览。
 * <p>聚合 match_usage_records 的召回命中率、匹配分数分布、证据充分度与来源融合。</p>
 */
@Data
public class MatchMonitorVO {

    /** 总检索次数 */
    private Long totalRetrievals;
    /** 召回命中次数（evidenceCount > 0） */
    private Long recallHitCount;
    /** 召回命中率（百分比，保留 2 位小数） */
    private Double recallHitRate;
    /** 平均检索耗时（毫秒） */
    private Double avgLatencyMs;
    /** 平均最高匹配分 */
    private Double avgTopScore;
    /** 平均匹配分 */
    private Double avgScore;
    /** 证据充分度等级分布：NONE / WEAK / PARTIAL / SUFFICIENT -> 次数 */
    private Map<String, Long> evidenceLevelDistribution;
    /** 检索来源融合分布：BOTH / VECTOR / KEYWORD -> 次数 */
    private Map<String, Long> sourceDistribution;
    /** 匹配分数区间分布 */
    private List<ScoreBucket> scoreBuckets;
    /** 近期低匹配度记录 */
    private List<RecentLowMatch> recentLowMatch;

    /** 匹配分数区间分布项 */
    public record ScoreBucket(
            String range,
            Long count
    ) {
    }

    /** 近期低匹配度记录项 */
    public record RecentLowMatch(
            Long groupId,
            Double topScore,
            String evidenceLevel,
            LocalDateTime occurredAt
    ) {
    }
}
