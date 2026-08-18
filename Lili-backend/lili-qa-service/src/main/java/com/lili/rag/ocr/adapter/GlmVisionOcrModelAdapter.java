package com.lili.rag.ocr.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lili.rag.assistant.support.ChatMedia;
import com.lili.rag.assistant.support.ChatMediaService;
import com.lili.rag.ocr.config.OcrProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 智谱 GLM-4.6V-Flash 视觉 OCR 适配器（免费，走已有 glmVisionChatModel）。 */
public class GlmVisionOcrModelAdapter implements OcrVisionModelAdapter {

    private static final Logger log = LoggerFactory.getLogger(GlmVisionOcrModelAdapter.class);

    private final OcrProperties.ModelOption option;
    private final ChatModel glmVisionChatModel;
    private final ChatMediaService chatMediaService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public GlmVisionOcrModelAdapter(
            OcrProperties.ModelOption option,
            ChatModel glmVisionChatModel,
            ChatMediaService chatMediaService) {
        this.option = option;
        this.glmVisionChatModel = glmVisionChatModel;
        this.chatMediaService = chatMediaService;
    }

    @Override
    public String modelId() {
        return option.getId();
    }

    @Override
    public String modelName() {
        return option.getName() != null ? option.getName() : option.getId();
    }

    @Override
    public OcrModelResult recognize(List<ChatMedia> media, String prompt, int maxTokens) {
        OcrModelResult result = new OcrModelResult();
        result.setModelId(modelId());
        result.setModelName(modelName());
        long start = System.currentTimeMillis();
        try {
            UserMessage userMessage = chatMediaService.buildUserMessage(prompt, media);
            ChatResponse response = glmVisionChatModel.call(new Prompt(userMessage));
            long duration = System.currentTimeMillis() - start;
            result.setDurationMs(duration);

            if (response == null || response.getResult() == null
                    || response.getResult().getOutput() == null
                    || response.getResult().getOutput().getText() == null) {
                result.setSuccess(false);
                result.setErrorMessage("GLM 视觉模型未返回内容");
                return result;
            }
            String content = response.getResult().getOutput().getText();
            result.setResultJson(extractJson(content));
            result.setSuccess(true);
            fillUsage(result, response);
            fillConfidence(result);
            return result;
        } catch (Exception e) {
            log.error("GLM 视觉识别失败: {}", e.getMessage(), e);
            result.setSuccess(false);
            result.setErrorMessage(e.getMessage());
            result.setDurationMs(System.currentTimeMillis() - start);
            return result;
        }
    }

    private void fillUsage(OcrModelResult result, ChatResponse response) {
        try {
            Usage usage = response.getMetadata() != null ? response.getMetadata().getUsage() : null;
            if (usage != null) {
                result.setPromptTokens(usage.getPromptTokens() != null ? usage.getPromptTokens() : 0);
                result.setCompletionTokens(usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0);
                result.setTotalTokens(usage.getTotalTokens() != null ? usage.getTotalTokens() : 0);
            }
        } catch (Exception e) {
            log.debug("读取 GLM usage 失败: {}", e.getMessage());
        }
    }

    private void fillConfidence(OcrModelResult result) {
        try {
            if (result.getResultJson() == null || result.getResultJson().isBlank()) {
                return;
            }
            JsonNode root = objectMapper.readTree(result.getResultJson());
            JsonNode confidence = root.path("confidence");
            if (confidence.isNumber()) {
                BigDecimal value = confidence.decimalValue();
                if (value.compareTo(BigDecimal.ZERO) >= 0 && value.compareTo(BigDecimal.ONE) <= 0) {
                    result.setConfidence(value);
                }
            }
        } catch (Exception e) {
            log.debug("解析 GLM 置信度失败: {}", e.getMessage());
        }
    }

    /** 剥掉 ```json 围栏，提取首个 JSON 对象。 */
    private String extractJson(String content) {
        if (content == null || content.isBlank()) {
            return "";
        }
        String trimmed = content.trim();
        int fence = trimmed.indexOf("```");
        if (fence >= 0) {
            int start = trimmed.indexOf('{', fence);
            int end = trimmed.lastIndexOf('}');
            if (start >= 0 && end > start) {
                return trimmed.substring(start, end + 1);
            }
        }
        int firstBrace = trimmed.indexOf('{');
        int lastBrace = trimmed.lastIndexOf('}');
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return trimmed.substring(firstBrace, lastBrace + 1);
        }
        return trimmed;
    }
}
