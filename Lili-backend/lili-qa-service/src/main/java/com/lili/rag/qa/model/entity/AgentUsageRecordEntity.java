package com.lili.rag.qa.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Agent 调用运行记录实体类（qa 服务本地镜像，写入共享表 agent_usage_records）。
 * <p>与 metrics-service 共用同一张表，供监控中心的 Agent 功能监控聚合展示。</p>
 */
@Data
@TableName("agent_usage_records")
public class AgentUsageRecordEntity {

    /** 记录主键 ID，自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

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

    /** Agent 本轮调用的工具次数 */
    private Integer toolCallCount;

    /** 调用耗时（毫秒） */
    private Long latencyMs;

    /** 调用是否成功 */
    private Boolean success;

    /** 失败原因 */
    private String errorMessage;

    /** 记录创建时间 */
    private LocalDateTime createdAt;
}
