package com.lili.rag.metrics.monitor.model.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 检索低匹配度记录（近期，用于预警）。
 */
@Data
public class MatchLowMatchVO {
    private Long groupId;
    private Double topScore;
    private String evidenceLevel;
    private LocalDateTime occurredAt;
}
