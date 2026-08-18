package com.lili.rag.ocr.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** OCR Prompt 模板，对应 ocr_prompt_templates 表。 */
@Data
@TableName("ocr_prompt_templates")
public class OcrPromptTemplateEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long recogTypeId;
    private Long schemaId;
    private String templateCode;
    private String templateName;
    /** 系统角色/前导语 */
    private String preamble;
    /** 提取规则 */
    private String rules;
    private Integer version;
    private Boolean isDefault;
    private Integer status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
