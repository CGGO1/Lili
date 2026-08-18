package com.lili.rag.ocr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.ocr.mapper.OcrCorrectionMapper;
import com.lili.rag.ocr.mapper.OcrTaskMapper;
import com.lili.rag.ocr.model.dto.OcrCorrectionRequest;
import com.lili.rag.ocr.model.entity.OcrCorrectionEntity;
import com.lili.rag.ocr.model.entity.OcrTaskEntity;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * OCR 人工纠错服务（反馈闭环）：
 * 人工修正结果写回 ocr_corrections，随后自动成为 few-shot 示例与评测样本来源。
 */
@Service
public class OcrCorrectionService {

    private final OcrTaskMapper taskMapper;
    private final OcrCorrectionMapper correctionMapper;
    private final ObjectMapper objectMapper;

    public OcrCorrectionService(
            OcrTaskMapper taskMapper,
            OcrCorrectionMapper correctionMapper,
            ObjectMapper objectMapper) {
        this.taskMapper = taskMapper;
        this.correctionMapper = correctionMapper;
        this.objectMapper = objectMapper;
    }

    public OcrCorrectionEntity save(OcrCorrectionRequest request, Long userId) {
        OcrTaskEntity task = taskMapper.selectByIdAndUserId(request.getTaskId(), userId);
        if (task == null) {
            throw new BusinessException("任务不存在或无权访问");
        }
        OcrCorrectionEntity entity = new OcrCorrectionEntity();
        entity.setTaskId(request.getTaskId());
        entity.setUserId(userId);
        try {
            entity.setCorrectedData(objectMapper.writeValueAsString(request.getCorrectedData()));
        } catch (Exception e) {
            throw new BusinessException("修正结果序列化失败: " + e.getMessage());
        }
        entity.setCorrectionNote(request.getCorrectionNote());
        entity.setUsedAsExample(true);
        entity.setCreatedAt(LocalDateTime.now());
        correctionMapper.insert(entity);
        return entity;
    }
}
