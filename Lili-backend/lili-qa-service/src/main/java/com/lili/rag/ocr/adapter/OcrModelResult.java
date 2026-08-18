package com.lili.rag.ocr.adapter;

import lombok.Data;

import java.math.BigDecimal;

/** 单个视觉模型的识别结果（含后续校验评分字段）。 */
@Data
public class OcrModelResult {

    private String modelId;
    private String modelName;
    private boolean success;
    /** 模型返回的原始 JSON 文本（已剥掉 Markdown 围栏） */
    private String resultJson;
    /** 模型自报置信度（0~1，可为空） */
    private BigDecimal confidence;
    private Integer promptTokens = 0;
    private Integer completionTokens = 0;
    private Integer totalTokens = 0;
    private BigDecimal costAmount = BigDecimal.ZERO;
    private Long durationMs = 0L;
    private String errorMessage;

    /** 以下由校验/评分阶段填充 */
    private Integer qualityScore;
    private Boolean passed;
}
