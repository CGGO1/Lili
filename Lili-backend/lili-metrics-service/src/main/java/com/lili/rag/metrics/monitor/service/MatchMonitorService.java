package com.lili.rag.metrics.monitor.service;

import com.lili.rag.metrics.monitor.model.vo.MatchMonitorVO;

/**
 * 检索匹配度监控聚合服务。
 */
public interface MatchMonitorService {

    /**
     * 获取检索匹配度监控总览。
     *
     * @param days 统计时间窗口（天），如 7 表示近 7 天
     * @return 监控总览
     */
    MatchMonitorVO getMatchMonitor(int days);
}
