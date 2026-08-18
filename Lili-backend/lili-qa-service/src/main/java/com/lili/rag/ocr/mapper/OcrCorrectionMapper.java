package com.lili.rag.ocr.mapper;

import com.lili.rag.ocr.model.entity.OcrCorrectionEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** OCR 人工纠错数据访问接口。 */
@Mapper
public interface OcrCorrectionMapper {

    int insert(OcrCorrectionEntity entity);

    List<OcrCorrectionEntity> selectByTaskId(@Param("taskId") Long taskId);

    /** 最近 N 条作为 few-shot 示例的纠错记录。 */
    List<OcrCorrectionEntity> selectRecentExamples(@Param("limit") int limit);
}
