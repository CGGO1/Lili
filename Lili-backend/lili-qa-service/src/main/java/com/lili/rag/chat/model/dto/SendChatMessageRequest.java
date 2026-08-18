package com.lili.rag.chat.model.dto;

import com.lili.rag.assistant.support.ChatMedia;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 发送聊天室消息请求体。
 */
@Data
public class SendChatMessageRequest implements Serializable {

    /** 消息内容 */
    private String content;

    /** 被引用（@ 回复 / 引用）的消息 ID，顶层消息为 null */
    private Long quotedMessageId;

    /** 消息携带的图片代理 URL 列表（如 /api/files/...），可空 */
    private List<String> imageUrls;

    /** 消息携带的媒体列表（图片/视频/文件，带类型），一次只能一种类型，可空 */
    private List<ChatMedia> media;
}
