package com.lili.rag.qa.service;

import com.lili.rag.metrics.collector.MatchUsageCollector;
import com.lili.rag.metrics.model.dto.MatchUsageRecordDTO;
import com.lili.rag.qa.mapper.MatchUsageRecordMapper;
import com.lili.rag.qa.model.entity.MatchUsageRecordEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * QA 服务的检索匹配度采集实现。
 * <p>异步、容错地写入共享表 {@code match_usage_records}（与 metrics-service 共用）。</p>
 */
@Service
@Slf4j
public class QaMatchUsageCollector implements MatchUsageCollector {

    private final MatchUsageRecordMapper matchUsageRecordMapper;

    public QaMatchUsageCollector(MatchUsageRecordMapper matchUsageRecordMapper) {
        this.matchUsageRecordMapper = matchUsageRecordMapper;
    }

    @Async
    @Override
    public void record(MatchUsageRecordDTO record) {
        try {
            MatchUsageRecordEntity entity = toEntity(record);
            matchUsageRecordMapper.insert(entity);
        } catch (Exception e) {
            // 统计记录不应影响业务主流程，捕获异常后仅记录日志
            log.error("检索匹配度记录保存失败: {}", e.getMessage(), e);
        }
    }

    private MatchUsageRecordEntity toEntity(MatchUsageRecordDTO dto) {
        MatchUsageRecordEntity entity = new MatchUsageRecordEntity();
        entity.setGroupId(dto.getGroupId());
        entity.setQuestionLength(dto.getQuestionLength());
        entity.setTopK(dto.getTopK());
        entity.setEvidenceCount(dto.getEvidenceCount());
        entity.setEvidenceLevel(dto.getEvidenceLevel());
        entity.setRecallHit(dto.getRecallHit());
        entity.setTopScore(dto.getTopScore());
        entity.setAvgScore(dto.getAvgScore());
        entity.setMinScore(dto.getMinScore());
        entity.setBothSourceCount(dto.getBothSourceCount());
        entity.setVectorCount(dto.getVectorCount());
        entity.setKeywordCount(dto.getKeywordCount());
        entity.setLatencyMs(dto.getLatencyMs());
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }
}
