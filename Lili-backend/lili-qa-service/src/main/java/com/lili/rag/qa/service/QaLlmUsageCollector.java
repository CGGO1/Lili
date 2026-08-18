package com.lili.rag.qa.service;

import com.lili.rag.metrics.collector.LlmUsageCollector;
import com.lili.rag.metrics.model.dto.LlmUsageRecordDTO;
import com.lili.rag.qa.mapper.LlmUsageRecordMapper;
import com.lili.rag.qa.model.entity.LlmUsageRecordEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * QA 服务的 LLM 用量采集实现。
 * <p>
 * 直接写入共享表 {@code llm_usage_records}（与 metrics-service 共用同一张表）。
 * 设计为异步、容错：统计记录失败不影响业务主流程。
 * </p>
 */
@Service
@Slf4j
public class QaLlmUsageCollector implements LlmUsageCollector {

    private final LlmUsageRecordMapper llmUsageRecordMapper;

    public QaLlmUsageCollector(LlmUsageRecordMapper llmUsageRecordMapper) {
        this.llmUsageRecordMapper = llmUsageRecordMapper;
    }

    @Async
    @Override
    public void record(LlmUsageRecordDTO record) {
        try {
            LlmUsageRecordEntity entity = toEntity(record);
            llmUsageRecordMapper.insert(entity);
            log.debug("LLM 用量记录已保存: module={}, endpoint={}, totalTokens={}",
                    entity.getModule(), entity.getEndpoint(), entity.getTotalTokens());
        } catch (Exception e) {
            // 统计记录不应影响业务主流程，捕获异常后仅记录日志
            log.error("LLM 用量记录保存失败: {}", e.getMessage(), e);
        }
    }

    private LlmUsageRecordEntity toEntity(LlmUsageRecordDTO dto) {
        LlmUsageRecordEntity entity = new LlmUsageRecordEntity();
        entity.setUserId(dto.getUserId());
        entity.setGroupId(dto.getGroupId());
        entity.setModule(dto.getModule());
        entity.setEndpoint(dto.getEndpoint());
        entity.setSessionId(dto.getSessionId());
        entity.setPromptTokens(dto.getPromptTokens());
        entity.setCompletionTokens(dto.getCompletionTokens());
        entity.setTotalTokens(dto.getTotalTokens());
        entity.setIsEstimated(dto.getIsEstimated());
        entity.setCostAmount(dto.getCostAmount());
        entity.setCostCurrency("CNY");
        entity.setLatencyMs(dto.getLatencyMs());
        entity.setSuccess(dto.getSuccess());
        entity.setErrorMessage(dto.getErrorMessage());
        entity.setModelName(dto.getModelName());
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }
}
