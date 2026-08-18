package com.lili.rag.metrics.monitor.controller;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.api.ApiResponse;
import com.lili.rag.metrics.monitor.model.vo.AgentMonitorVO;
import com.lili.rag.metrics.monitor.model.vo.InfrastructureComponentVO;
import com.lili.rag.metrics.monitor.model.vo.MatchMonitorVO;
import com.lili.rag.metrics.monitor.model.vo.MonitorOverviewVO;
import com.lili.rag.metrics.monitor.model.vo.VectorCollectionVO;
import com.lili.rag.metrics.monitor.service.AgentMonitorService;
import com.lili.rag.metrics.monitor.service.InfrastructureMonitorService;
import com.lili.rag.metrics.monitor.service.MatchMonitorService;
import com.lili.rag.metrics.monitor.service.VectorMonitorService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 监控中心对外接口（仅系统管理员可见）。
 * <p>聚合 docker 内中间件、向量库的真实运行状态，以及 Agent 调用与检索匹配度的业务指标，
 * 解决「使用结果看不见」的痛点。</p>
 */
@RestController
@RequestMapping("/api/admin/monitor")
public class MonitorController {

    private final CurrentUserService currentUserService;
    private final InfrastructureMonitorService infrastructureMonitorService;
    private final VectorMonitorService vectorMonitorService;
    private final AgentMonitorService agentMonitorService;
    private final MatchMonitorService matchMonitorService;

    public MonitorController(CurrentUserService currentUserService,
                             InfrastructureMonitorService infrastructureMonitorService,
                             VectorMonitorService vectorMonitorService,
                             AgentMonitorService agentMonitorService,
                             MatchMonitorService matchMonitorService) {
        this.currentUserService = currentUserService;
        this.infrastructureMonitorService = infrastructureMonitorService;
        this.vectorMonitorService = vectorMonitorService;
        this.agentMonitorService = agentMonitorService;
        this.matchMonitorService = matchMonitorService;
    }

    /** 中间件/基础设施健康总览 */
    @GetMapping("/infrastructure")
    public ApiResponse<List<InfrastructureComponentVO>> infrastructure() {
        currentUserService.requireSystemAdmin();
        return ApiResponse.success(infrastructureMonitorService.probeAll());
    }

    /** 向量监控：Milvus collection 与实体数 */
    @GetMapping("/vector")
    public ApiResponse<List<VectorCollectionVO>> vector() {
        currentUserService.requireSystemAdmin();
        return ApiResponse.success(vectorMonitorService.listCollections());
    }

    /** Agent 功能监控：调用次数、成功率、耗时、工具调用与近期失败 */
    @GetMapping("/agent")
    public ApiResponse<AgentMonitorVO> agent(@RequestParam(value = "days", defaultValue = "7") int days) {
        currentUserService.requireSystemAdmin();
        return ApiResponse.success(agentMonitorService.getAgentMonitor(days));
    }

    /** 检索匹配度监控：召回命中率、匹配分数分布、证据充分度与来源融合 */
    @GetMapping("/match")
    public ApiResponse<MatchMonitorVO> match(@RequestParam(value = "days", defaultValue = "7") int days) {
        currentUserService.requireSystemAdmin();
        return ApiResponse.success(matchMonitorService.getMatchMonitor(days));
    }

    /** 一屏聚合：健康 + 向量概况 */
    @GetMapping("/overview")
    public ApiResponse<MonitorOverviewVO> overview() {
        currentUserService.requireSystemAdmin();
        List<InfrastructureComponentVO> components = infrastructureMonitorService.probeAll();
        List<VectorCollectionVO> collections = vectorMonitorService.listCollections();

        int total = components.size();
        int up = (int) components.stream()
                .filter(c -> "UP".equals(c.status())).count();
        int down = total - up;
        long totalVectors = collections.stream()
                .mapToLong(c -> c.entityCount() == null ? 0 : c.entityCount()).sum();

        return ApiResponse.success(new MonitorOverviewVO(
                total, up, down, collections.size(), totalVectors, components, collections));
    }
}
