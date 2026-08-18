package com.lili.rag.ocr.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** OCR 识别类型（业务单据类型），对应 ocr_recog_types 表。 */
@Data
@TableName("ocr_recog_types")
public class OcrRecogTypeEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 类型编码，如 GENERAL */
    private String typeCode;
    /** 类型名称 */
    private String typeName;
    private String description;
    /** 默认输出结构 ID */
    private Long defaultSchemaId;
    /** 默认 Prompt 模板 ID */
    private Long defaultPromptId;
    /** 0 禁用 1 启用 */
    private Integer status;
    private Integer sortOrder;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
