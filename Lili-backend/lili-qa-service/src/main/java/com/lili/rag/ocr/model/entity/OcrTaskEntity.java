package com.lili.rag.ocr.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** OCR 识别任务，对应 ocr_tasks 表。 */
@Data
@TableName("ocr_tasks")
public class OcrTaskEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String taskNo;
    private Long userId;
    private Long groupId;
    private Long recogTypeId;
    private Long schemaId;
    private Long promptTemplateId;
    /** 图片地址 JSON 数组（data URL 或 /api/files/ 代理 URL） */
    private String imageRefs;
    /** PROCESSING/SUCCESS/FAILED */
    private String taskStatus;
    private String bestModelId;
    private String bestModelName;
    private String resultData;
    private Integer qualityScore;
    private BigDecimal confidence;
    private String issues;
    private Boolean judgePassed;
    private String judgeDetail;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
    private BigDecimal costAmount;
    private Long latencyMs;
    private String errorMessage;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
