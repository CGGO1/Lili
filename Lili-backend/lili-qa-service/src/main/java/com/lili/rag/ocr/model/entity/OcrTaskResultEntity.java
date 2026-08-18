package com.lili.rag.ocr.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** OCR 各模型识别结果，对应 ocr_task_results 表。 */
@Data
@TableName("ocr_task_results")
public class OcrTaskResultEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long taskId;
    private String modelId;
    private String modelName;
    private String resultData;
    private Integer qualityScore;
    private Boolean passed;
    private String issues;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
    private BigDecimal costAmount;
    private Long durationMs;
    private Boolean success;
    private String errorMessage;
    private LocalDateTime createdAt;
}
