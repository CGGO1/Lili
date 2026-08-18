package com.lili.rag.ocr.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** OCR 人工纠错记录（反馈闭环），对应 ocr_corrections 表。 */
@Data
@TableName("ocr_corrections")
public class OcrCorrectionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long taskId;
    private Long userId;
    /** 人工修正后的完整结果 JSON */
    private String correctedData;
    private String correctionNote;
    /** 是否作为 few-shot 示例沉淀 */
    private Boolean usedAsExample;
    private LocalDateTime createdAt;
}
