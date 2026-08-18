package com.lili.rag.chat.model.vo;

import com.lili.rag.assistant.support.ChatMedia;

import java.util.List;

/**
 * 聊天室消息视图对象，返回给前端展示。
 *
 * @param id               消息 ID
 * @param groupId          关联群组 / 聊天室 ID
 * @param senderType       发送者类型：USER | BOT
 * @param senderUserId     发送者用户 ID，机器人为 null
 * @param senderCode       发送者账号
 * @param senderName       发送者显示名
 * @param content          消息内容
 * @param imageUrls        消息携带的图片代理 URL 列表（无图片为空列表）
 * @param quotedMessageId  被引用消息 ID
 * @param quotedContent    被引用消息内容快照
 * @param quotedSenderName 被引用消息发送者显示名
 * @param deleted          是否已撤回
 * @param createdAt        创建时间（ISO 字符串）
 * @param isOwn            当前用户是否发送
 * @param canDelete        当前用户是否可撤回（本人或群组所有者）
 * @param isBot            是否机器人（厘里）消息
 * @param readCount        已读人数（不含发送者本人）
 */
public record ChatMessageVO(
        Long id,
        Long groupId,
        String senderType,
        Long senderUserId,
        String senderCode,
        String senderName,
        String content,
        List<String> imageUrls,
        List<ChatMedia> media,
        Long quotedMessageId,
        String quotedContent,
        String quotedSenderName,
        boolean deleted,
        String createdAt,
        boolean isOwn,
        boolean canDelete,
        boolean isBot,
        int readCount
) {
}
