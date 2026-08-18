package com.lili.rag.ocr.mapper;

import com.lili.rag.ocr.model.entity.OcrTaskResultEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** OCR 各模型识别结果数据访问接口。 */
@Mapper
public interface OcrTaskResultMapper {

    int batchInsert(@Param("list") List<OcrTaskResultEntity> list);

    List<OcrTaskResultEntity> selectByTaskId(@Param("taskId") Long taskId);
}
