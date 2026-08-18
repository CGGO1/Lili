package com.lili.rag.metrics.collector;

import com.lili.rag.metrics.model.dto.AgentUsageRecordDTO;

/**
 * Agent（ReAct 智能体）调用统一采集接口。
 * <p>qa-service 在 {@code AssistantAgentFacade} 每次执行 Agent 调用后调用本接口记录调用情况，
 * 最终由采集实现异步落库到共享表 {@code agent_usage_records}，供监控中心聚合展示。</p>
 */
public interface AgentUsageCollector {
    /**
     * 异步记录一次 Agent 调用的运行情况。
     * 此方法不阻塞调用方主链路。
     */
    void record(AgentUsageRecordDTO record);
}
