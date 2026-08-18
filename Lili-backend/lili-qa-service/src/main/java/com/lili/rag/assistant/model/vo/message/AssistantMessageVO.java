package com.lili.rag.assistant.model.vo.message;

import com.lili.rag.assistant.model.enums.AssistantMessageRole;
import com.lili.rag.assistant.model.enums.AssistantToolMode;
import com.lili.rag.assistant.support.ChatMedia;

import java.time.LocalDateTime;
import java.util.List;

public record AssistantMessageVO(
        /**
         * 消息ID
         */
        Long messageId,
        /**
         * 所属会话ID
         */
        Long sessionId,
        /**
         * 消息角色（USER/ASSISTANT/TOOL）
         */
        AssistantMessageRole role,
        /**
         * 消息产生时的工具模式
         */
        AssistantToolMode toolMode,
        /**
         * 知识库组ID
         */
        Long groupId,
        /**
         * 消息文本内容
         */
        String content,
        /**
         * 结构化负载数据（JSON格式）
         */
        String structuredPayload,
        /**
         * 用户上传的媒体列表（图片/视频/文件，带类型）
         * <p>选填，仅 USER 角色消息可能携带；用于历史回看时还原媒体内容</p>
         */
        List<ChatMedia> media,
        /**
         * 消息创建时间
         */
        LocalDateTime createdAt
) {
}
