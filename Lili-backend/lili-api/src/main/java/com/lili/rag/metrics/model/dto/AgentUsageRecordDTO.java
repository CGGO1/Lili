package com.lili.rag.metrics.model.dto;

import lombok.Builder;
import lombok.Data;

/**
 * Agent 调用运行记录数据传输对象。
 * <p>用于 qa-service 在 Agent 调用完成后上报运行情况，最终转换为实体类持久化。</p>
 */
@Data
@Builder
public class AgentUsageRecordDTO {

    /** 调用用户 ID */
    private Long userId;

    /** 知识库组 ID */
    private Long groupId;

    /** 助手会话 ID */
    private String sessionId;

    /** 工具模式：CHAT / KB_SEARCH */
    private String toolMode;

    /** 调用端点：assistant/chat, assistant/chat/stream, assistant/chat/history */
    private String endpoint;

    /** 本次对话使用的模型 ID */
    private String model;

    /** Agent 本轮调用的工具次数（未使用工具时为 0） */
    @Builder.Default
    private Integer toolCallCount = 0;

    /** 调用耗时（毫秒） */
    private Long latencyMs;

    /** 调用是否成功，默认 true */
    @Builder.Default
    private Boolean success = true;

    /** 失败原因，调用失败时记录 */
    private String errorMessage;
}
