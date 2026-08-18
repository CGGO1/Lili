package com.lili.rag.ocr.mapper;

import com.lili.rag.ocr.model.entity.OcrTaskEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** OCR 识别任务数据访问接口。 */
@Mapper
public interface OcrTaskMapper {

    int insert(OcrTaskEntity entity);

    int update(OcrTaskEntity entity);

    OcrTaskEntity selectById(@Param("id") Long id);

    OcrTaskEntity selectByIdAndUserId(@Param("id") Long id, @Param("userId") Long userId);

    List<OcrTaskEntity> selectByUserId(
            @Param("userId") Long userId,
            @Param("limit") int limit);
}
