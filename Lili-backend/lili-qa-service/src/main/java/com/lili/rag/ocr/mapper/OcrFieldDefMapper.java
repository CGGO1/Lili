package com.lili.rag.ocr.mapper;

import com.lili.rag.ocr.model.entity.OcrFieldDefEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** OCR 字段定义数据访问接口。 */
@Mapper
public interface OcrFieldDefMapper {

    List<OcrFieldDefEntity> selectByRecogTypeId(@Param("recogTypeId") Long recogTypeId);
}
