package com.lili.rag.api.mq;

import com.lili.rag.metrics.LlmEndpoint;
import com.lili.rag.metrics.LlmModule;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

/**
 * LLM 用量上报事件（qa / assistant / chat -> metrics-service）。
 * <p>
 * 用量统计是<b>旁路能力</b>：它不能拖慢问答主链路，也不该因为 metrics-service
 * 重启而丢数据或抛异常打断用户请求。走 MQ 正好同时满足这两点
 * ——生产端只管发，消费端慢慢落库，队列本身提供缓冲与重投。
 * </p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmUsageMessage implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long userId;
    private Long groupId;
    private LlmModule module;
    private LlmEndpoint endpoint;
    private String model;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
    private Long latencyMs;
    private Boolean success;
    private String errorMessage;
    private String bizId;
    private Instant occurredAt;
}
