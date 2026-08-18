package com.lili.rag.metrics.monitor.service;

import com.lili.rag.metrics.monitor.model.vo.AgentMonitorVO;

/**
 * Agent 功能监控聚合服务。
 */
public interface AgentMonitorService {

    /**
     * 获取 Agent 调用监控总览。
     *
     * @param days 统计时间窗口（天），如 7 表示近 7 天
     * @return 监控总览
     */
    AgentMonitorVO getAgentMonitor(int days);
}
