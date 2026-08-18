package com.lili.rag.ocr.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** OCR 输出结构模板，对应 ocr_schemas 表。 */
@Data
@TableName("ocr_schemas")
public class OcrSchemaEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long recogTypeId;
    private String schemaCode;
    private String schemaName;
    /** 结构定义 JSON（含 fieldCodes） */
    private String schemaContent;
    /** 渲染后的 JSON 输出模板 */
    private String jsonTemplate;
    /** 渲染后的字段描述文本 */
    private String fieldDescText;
    private Integer version;
    private Boolean isDefault;
    private Integer status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
