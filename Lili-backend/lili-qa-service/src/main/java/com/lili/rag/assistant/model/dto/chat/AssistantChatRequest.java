package com.lili.rag.assistant.model.dto.chat;

import com.lili.rag.assistant.model.enums.AssistantToolMode;
import com.lili.rag.assistant.support.ChatMedia;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record AssistantChatRequest(
        /**
         * 会话ID，标识本次聊天所属的会话
         * <p>必填，必须为正整数</p>
         */
        @NotNull(message = "sessionId 不能为空")
        @Positive(message = "sessionId 非法")
        Long sessionId,
        /**
         * 用户输入的聊天消息内容
         * <p>可为空，但仅当同时上传了图片（imageUrls 非空）时才允许为空；最大长度4000个字符</p>
         */
        @Size(max = 4000, message = "message 长度不能超过 4000")
        String message,
        /**
         * 工具模式，指定当前对话的工作模式
         * <p>必填，可选值：{@link AssistantToolMode#CHAT 纯对话模式}、{@link AssistantToolMode#KB_SEARCH 知识库检索模式}</p>
         */
        @NotNull(message = "toolMode 不能为空")
        AssistantToolMode toolMode,
        /**
         * 知识库组ID，仅当 toolMode 为 {@link AssistantToolMode#KB_SEARCH} 时必须填写
         * <p>选填，如果填写则必须为正整数；CHAT 模式下不应传递此字段</p>
         */
        @Positive(message = "groupId 非法")
        Long groupId,
        /**
         * 对话模型 ID，可选；不传时使用后端默认模型（glm-4.7-flash）
         */
        String model,
        /**
         * 用户上传的图片地址列表（/api/files 代理 URL 或 base64 data URL）
         * <p>选填；上传图片时后端会自动路由到视觉模型并附带图片内容。
         * 与 message 至少需提供其一，二者可同时提供。</p>
         */
        List<String> imageUrls,
        List<ChatMedia> media
) {
}
