package com.lili.rag.metrics.monitor.service;

import com.lili.rag.metrics.mapper.AgentUsageRecordMapper;
import com.lili.rag.metrics.monitor.model.vo.AgentFailureVO;
import com.lili.rag.metrics.monitor.model.vo.AgentMonitorVO;
import com.lili.rag.metrics.monitor.model.vo.AgentSummaryVO;
import com.lili.rag.metrics.monitor.model.vo.AgentToolModeStatVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Agent 功能监控聚合实现。
 */
@Service
@Slf4j
public class AgentMonitorServiceImpl implements AgentMonitorService {

    private final AgentUsageRecordMapper agentUsageRecordMapper;

    public AgentMonitorServiceImpl(AgentUsageRecordMapper agentUsageRecordMapper) {
        this.agentUsageRecordMapper = agentUsageRecordMapper;
    }

    @Override
    public AgentMonitorVO getAgentMonitor(int days) {
        int window = days > 0 ? days : 7;
        LocalDateTime since = LocalDateTime.now().minusDays(window);

        AgentSummaryVO summary = agentUsageRecordMapper.selectAgentSummary(since);
        List<AgentToolModeStatVO> byTool = agentUsageRecordMapper.selectAgentByToolMode(since);
        List<AgentFailureVO> failures = agentUsageRecordMapper.selectRecentAgentFailures(since, 20);

        long total = zeroIfNull(summary.getTotalCalls());
        long success = zeroIfNull(summary.getSuccessCalls());
        long failed = zeroIfNull(summary.getFailedCalls());
        long toolCalls = zeroIfNull(summary.getTotalToolCalls());
        double successRate = total > 0 ? Math.round(success * 1000.0 / total) / 10.0 : 0.0;
        double avgTool = total > 0 ? Math.round(toolCalls * 1000.0 / total) / 10.0 : 0.0;

        List<AgentMonitorVO.ToolModeStat> byToolMode = new ArrayList<>(byTool.size());
        for (AgentToolModeStatVO s : byTool) {
            long c = zeroIfNull(s.getCalls());
            long sc = zeroIfNull(s.getSuccessCalls());
            double sr = c > 0 ? Math.round(sc * 1000.0 / c) / 10.0 : 0.0;
            byToolMode.add(new AgentMonitorVO.ToolModeStat(
                    s.getToolMode(), c, sr, s.getAvgLatencyMs(), s.getTotalToolCalls()));
        }

        List<AgentMonitorVO.RecentFailure> recentFailures = new ArrayList<>(failures.size());
        for (AgentFailureVO f : failures) {
            recentFailures.add(new AgentMonitorVO.RecentFailure(
                    f.getEndpoint(), f.getErrorMessage(), f.getOccurredAt()));
        }

        AgentMonitorVO vo = new AgentMonitorVO();
        vo.setTotalCalls(total);
        vo.setSuccessCalls(success);
        vo.setFailedCalls(failed);
        vo.setSuccessRate(successRate);
        vo.setAvgLatencyMs(summary.getAvgLatencyMs());
        vo.setTotalToolCalls(toolCalls);
        vo.setAvgToolCallsPerCall(avgTool);
        vo.setByToolMode(byToolMode);
        vo.setRecentFailures(recentFailures);
        return vo;
    }

    private long zeroIfNull(Long value) {
        return value == null ? 0L : value;
    }
}
