package com.lili.rag.ocr.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** OCR 可提取字段定义（字段池），对应 ocr_field_defs 表。 */
@Data
@TableName("ocr_field_defs")
public class OcrFieldDefEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long recogTypeId;
    /** 字段编码（程序引用键，如 orderNo） */
    private String fieldCode;
    /** 字段中文名 */
    private String fieldName;
    /** string/number/date/enum/array/object/boolean */
    private String fieldType;
    /** 给大模型的提取提示 */
    private String fieldDesc;
    /** 枚举值 JSON 数组 */
    private String enumValues;
    private String unit;
    private Boolean required;
    /** 父字段 ID（嵌套结构） */
    private Long parentId;
    private Integer sortOrder;
    /** 系统保留字段 */
    private Boolean systemLocked;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
