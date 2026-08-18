package com.lili.rag.qa.service;

import com.lili.rag.metrics.collector.AgentUsageCollector;
import com.lili.rag.metrics.model.dto.AgentUsageRecordDTO;
import com.lili.rag.qa.mapper.AgentUsageRecordMapper;
import com.lili.rag.qa.model.entity.AgentUsageRecordEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * QA 服务的 Agent 调用采集实现。
 * <p>异步、容错地写入共享表 {@code agent_usage_records}（与 metrics-service 共用）。</p>
 */
@Service
@Slf4j
public class QaAgentUsageCollector implements AgentUsageCollector {

    private final AgentUsageRecordMapper agentUsageRecordMapper;

    public QaAgentUsageCollector(AgentUsageRecordMapper agentUsageRecordMapper) {
        this.agentUsageRecordMapper = agentUsageRecordMapper;
    }

    @Async
    @Override
    public void record(AgentUsageRecordDTO record) {
        try {
            AgentUsageRecordEntity entity = toEntity(record);
            agentUsageRecordMapper.insert(entity);
        } catch (Exception e) {
            // 统计记录不应影响业务主流程，捕获异常后仅记录日志
            log.error("Agent 调用记录保存失败: {}", e.getMessage(), e);
        }
    }

    private AgentUsageRecordEntity toEntity(AgentUsageRecordDTO dto) {
        AgentUsageRecordEntity entity = new AgentUsageRecordEntity();
        entity.setUserId(dto.getUserId());
        entity.setGroupId(dto.getGroupId());
        entity.setSessionId(dto.getSessionId());
        entity.setToolMode(dto.getToolMode());
        entity.setEndpoint(dto.getEndpoint());
        entity.setModel(dto.getModel());
        entity.setToolCallCount(dto.getToolCallCount());
        entity.setLatencyMs(dto.getLatencyMs());
        entity.setSuccess(dto.getSuccess());
        entity.setErrorMessage(dto.getErrorMessage());
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }
}
