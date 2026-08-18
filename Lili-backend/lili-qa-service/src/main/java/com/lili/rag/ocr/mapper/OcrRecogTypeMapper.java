package com.lili.rag.ocr.mapper;

import com.lili.rag.ocr.model.entity.OcrRecogTypeEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** OCR 识别类型数据访问接口。 */
@Mapper
public interface OcrRecogTypeMapper {

    OcrRecogTypeEntity selectById(@Param("id") Long id);

    OcrRecogTypeEntity selectByCode(@Param("typeCode") String typeCode);

    List<OcrRecogTypeEntity> selectEnabled();
}
