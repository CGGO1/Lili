package com.lili.rag.metrics.monitor.model.vo;

import lombok.Data;

/**
 * 检索证据充分度等级分布统计。
 */
@Data
public class MatchLevelStatVO {
    private String evidenceLevel;
    private Long count;
}
