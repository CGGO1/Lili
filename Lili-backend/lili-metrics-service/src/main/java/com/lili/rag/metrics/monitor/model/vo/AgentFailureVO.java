package com.lili.rag.metrics.monitor.model.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * Agent 调用失败记录（近期）。
 */
@Data
public class AgentFailureVO {
    private String endpoint;
    private String errorMessage;
    private LocalDateTime occurredAt;
}
