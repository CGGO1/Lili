package com.lili.rag.chat.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 聊天室消息已读回执实体，映射 chat_read_receipts 表。
 *
 * <p>仅记录「非发送者」成员的已读行为；同一用户对同一条消息多次上报由唯一约束去重。</p>
 */
@TableName("chat_read_receipts")
@Data
public class ChatReadReceipt {

    /** 主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联消息 ID */
    private Long messageId;

    /** 已读成员用户 ID */
    private Long userId;

    /** 已读时间 */
    private LocalDateTime readAt;
}
