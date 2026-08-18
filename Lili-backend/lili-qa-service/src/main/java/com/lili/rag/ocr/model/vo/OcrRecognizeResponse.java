package com.lili.rag.ocr.model.vo;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/** OCR 识别响应。 */
@Data
public class OcrRecognizeResponse {

    private Long taskId;
    private String taskNo;
    private boolean success;
    private Integer qualityScore;
    private BigDecimal confidence;
    private Boolean judgePassed;
    private Long totalDurationMs;
    private BestResult bestResult;
    private List<ModelResultSummary> allResults;
    private String errorMessage;

    @Data
    public static class BestResult {
        private String modelId;
        private String modelName;
        private JsonNode data;
        private Integer qualityScore;
        private boolean passed;
        private List<Issue> issues;
    }

    @Data
    public static class ModelResultSummary {
        private String modelId;
        private String modelName;
        private Integer qualityScore;
        private boolean passed;
        private boolean success;
        private BigDecimal costAmount;
        private Long durationMs;
        private String errorMessage;
    }

    /** 校验/裁判问题。 */
    public record Issue(String field, String code, String message) {
    }
}
