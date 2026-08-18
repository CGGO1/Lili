package com.lili.rag.ocr.model.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** OCR 任务详情（供前端查看历史）。 */
@Data
public class OcrTaskVO {

    private Long id;
    private String taskNo;
    private String recogTypeCode;
    private String taskStatus;
    private String bestModelId;
    private String bestModelName;
    private String resultData;
    private Integer qualityScore;
    private BigDecimal confidence;
    private Boolean judgePassed;
    private String issues;
    private String errorMessage;
    private Long latencyMs;
    private LocalDateTime createdAt;
    private List<OcrTaskResultVO> results;

    @Data
    public static class OcrTaskResultVO {
        private Long id;
        private String modelId;
        private String modelName;
        private String resultData;
        private Integer qualityScore;
        private Boolean passed;
        private String issues;
        private Boolean success;
        private String errorMessage;
        private BigDecimal costAmount;
        private Long durationMs;
    }
}
