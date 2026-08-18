package com.lili.rag.metrics.collector;

import com.lili.rag.metrics.model.dto.MatchUsageRecordDTO;

/**
 * 检索匹配度统一采集接口。
 * <p>qa-service 在每次检索（{@code ReadyChunkDocumentRetriever}）完成后调用本接口记录匹配质量，
 * 最终由采集实现异步落库到共享表 {@code match_usage_records}，供监控中心聚合展示。</p>
 */
public interface MatchUsageCollector {
    /**
     * 异步记录一次检索的匹配度情况。
     * 此方法不阻塞调用方主链路。
     */
    void record(MatchUsageRecordDTO record);
}
