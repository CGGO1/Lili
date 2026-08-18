package com.lili.rag.chat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;

/**
 * 对话模型配置属性，前缀 {@code lili.chat}。
 * <p>
 * 定义前端可选的对话模型列表和默认模型。
 * 模型 ID 必须与对应模型服务商的命名完全一致（如 DeepSeek / 智谱），
 * 否则 API 调用会失败或计费异常。
 * </p>
 */
@Validated
@ConfigurationProperties(prefix = "lili.chat")
@Data
public class ChatModelProperties {

    /**
     * 默认对话模型 ID（未指定时使用）。
     */
    private String defaultModel = "deepseek-v4-flash";

    /**
     * 视觉（多模态）模型 ID，用于用户上传图片时的图文理解。
     * <p>当前由配置 lili.chat.vision-model 指向智谱免费视觉模型 glm-4.6v-flash；
     * 携带图片的请求会由 QaChatService / AssistantService 强制切换到该模型，
     * 且模型必须位于 available-models 白名单内，不允许调用白名单之外的任何模型。</p>
     */
    private String visionModel = "";

    /**
     * 前端可选择的可用模型列表。
     */
    private List<ModelOption> availableModels = new ArrayList<>();

    /**
     * 模型选项（ID + 显示名）。
     */
    @Data
    public static class ModelOption {
        /** 传给对话模型 API 的模型标识（当前为 DeepSeek 模型名） */
        private String id;
        /** 前端下拉框显示名称 */
        private String label;
        /**
         * 是否在前端模型选择器中隐藏。
         * 视觉模型（GLM-4.6V-Flash / GLM-4V-Flash）仍保留在白名单内用于上传图片时自动切换，
         * 但不展示给用户手动选择。
         */
        private Boolean hidden;
    }
}
