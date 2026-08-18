package com.lili.rag.metrics.monitor.service;

import com.lili.rag.metrics.monitor.model.vo.InfrastructureComponentVO;

import java.util.List;

/**
 * 基础设施/中间件健康探活。
 */
public interface InfrastructureMonitorService {
    List<InfrastructureComponentVO> probeAll();
}
