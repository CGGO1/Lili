package com.lili.rag.metrics.monitor.model.vo;

import lombok.Data;

/**
 * 检索匹配分数区间分布（按每次检索的 avg_score 落入的区间计数）。
 */
@Data
public class MatchScoreBucketVO {
    private Long noHit;
    private Long b0_03;
    private Long b03_05;
    private Long b05_07;
    private Long b07_09;
    private Long b09_10;
}
