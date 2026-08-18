package com.lili.rag.chat.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 聊天室消息实体，映射 chat_messages 表。
 *
 * <p>sender_type 区分消息来源：USER（群组成员）或 BOT（AI 机器人「厘里」）。
 * 机器人消息的 sender_user_id 为 NULL，仅以 sender_code / sender_name 标识。</p>
 */
@TableName("chat_messages")
@Data
public class ChatMessage {

    /** 主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联群组 / 聊天室 ID */
    private Long groupId;

    /** 发送者类型：USER | BOT */
    private String senderType;

    /** 发送者用户 ID，机器人为 NULL */
    private Long senderUserId;

    /** 发送者账号（冗余快照） */
    private String senderCode;

    /** 发送者显示名（冗余快照） */
    private String senderName;

    /** 消息内容 */
    private String content;

    /** 消息携带的图片代理 URL，JSON 数组字符串（如 ["/api/files/..."]），无图片为 NULL */
    private String imageUrls;

    /** 被引用消息 ID（@ 回复 / 引用），NULL 表示普通消息 */
    private Long quotedMessageId;

    /** 被引用消息内容快照（发送时写入） */
    private String quotedContent;

    /** 被引用消息发送者显示名快照 */
    private String quotedSenderName;

    /** 逻辑删除标记（撤回） */
    private Boolean deleted;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;
}
