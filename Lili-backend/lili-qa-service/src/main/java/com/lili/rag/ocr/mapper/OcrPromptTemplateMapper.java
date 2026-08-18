package com.lili.rag.ocr.mapper;

import com.lili.rag.ocr.model.entity.OcrPromptTemplateEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** OCR Prompt 模板数据访问接口。 */
@Mapper
public interface OcrPromptTemplateMapper {

    OcrPromptTemplateEntity selectById(@Param("id") Long id);

    OcrPromptTemplateEntity selectDefaultByRecogTypeId(@Param("recogTypeId") Long recogTypeId);

    List<OcrPromptTemplateEntity> selectByRecogTypeId(@Param("recogTypeId") Long recogTypeId);
}
