package com.lili.rag.metrics.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Agent 调用运行记录实体类（metrics-service 读取侧镜像，表 agent_usage_records）。
 */
@Data
@TableName("agent_usage_records")
public class AgentUsageRecordEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private Long groupId;
    private String sessionId;
    private String toolMode;
    private String endpoint;
    private String model;
    private Integer toolCallCount;
    private Long latencyMs;
    private Boolean success;
    private String errorMessage;
    private LocalDateTime createdAt;
}
