package com.lili.rag.ocr.adapter;

import com.lili.rag.assistant.support.ChatMedia;

import java.util.List;

/** 视觉模型 OCR 适配器接口（支持多模型扩展）。 */
public interface OcrVisionModelAdapter {

    /** 模型 ID（对应 lili.ocr.models[].id）。 */
    String modelId();

    /** 模型展示名。 */
    String modelName();

    /** 对图片/文件（图片、PDF、Word、Excel 等）执行结构化识别。 */
    OcrModelResult recognize(List<ChatMedia> media, String prompt, int maxTokens);
}
