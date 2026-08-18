package com.lili.rag.ocr.mapper;

import com.lili.rag.ocr.model.entity.OcrSchemaEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** OCR 输出结构数据访问接口。 */
@Mapper
public interface OcrSchemaMapper {

    OcrSchemaEntity selectById(@Param("id") Long id);

    OcrSchemaEntity selectByRecogTypeIdAndCode(
            @Param("recogTypeId") Long recogTypeId,
            @Param("schemaCode") String schemaCode);

    OcrSchemaEntity selectDefaultByRecogTypeId(@Param("recogTypeId") Long recogTypeId);

    List<OcrSchemaEntity> selectByRecogTypeId(@Param("recogTypeId") Long recogTypeId);
}
