package com.lili.rag.ocr.model.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.Map;

/** OCR 人工纠错请求。 */
@Data
public class OcrCorrectionRequest {

    /** 识别任务 ID */
    @NotNull(message = "任务ID不能为空")
    private Long taskId;

    /** 人工修正后的完整结果（与识别返回的 data 同构） */
    @NotNull(message = "修正结果不能为空")
    private Map<String, Object> correctedData;

    private String correctionNote;
}
