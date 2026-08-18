package com.lili.rag.ocr.adapter;

import com.lili.rag.assistant.support.ChatMediaService;
import com.lili.rag.ocr.config.OcrProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 根据配置构建启用的视觉模型适配器。
 * 保持原有模型体系：只使用 Lili 已有的 GLM 视觉模型（glmVisionChatModel），不引入新模型。
 */
@Component
public class OcrModelAdapterFactory {

    private static final Logger log = LoggerFactory.getLogger(OcrModelAdapterFactory.class);

    private final OcrProperties properties;
    private final ChatModel glmVisionChatModel;
    private final ChatMediaService chatMediaService;

    public OcrModelAdapterFactory(
            OcrProperties properties,
            @Qualifier("glmVisionChatModel") ChatModel glmVisionChatModel,
            ChatMediaService chatMediaService) {
        this.properties = properties;
        this.glmVisionChatModel = glmVisionChatModel;
        this.chatMediaService = chatMediaService;
    }

    /** 构建全部启用且配置完备的适配器；请求指定 modelIds 时按 ID 过滤。 */
    public List<OcrVisionModelAdapter> buildEnabledAdapters(List<String> modelIds) {
        List<OcrVisionModelAdapter> adapters = new ArrayList<>();
        for (OcrProperties.ModelOption option : properties.getModels()) {
            if (!option.isEnabled()) {
                continue;
            }
            if (modelIds != null && !modelIds.isEmpty() && !modelIds.contains(option.getId())) {
                continue;
            }
            OcrVisionModelAdapter adapter = build(option);
            if (adapter != null) {
                adapters.add(adapter);
            }
        }
        return adapters;
    }

    private OcrVisionModelAdapter build(OcrProperties.ModelOption option) {
        String type = option.getType() == null ? "" : option.getType().trim().toLowerCase();
        if ("glm".equals(type)) {
            return new GlmVisionOcrModelAdapter(option, glmVisionChatModel, chatMediaService);
        }
        log.warn("不支持的 OCR 模型类型: {}（模型 {}），当前仅支持原有 GLM 视觉模型",
                type, option.getId());
        return null;
    }
}
