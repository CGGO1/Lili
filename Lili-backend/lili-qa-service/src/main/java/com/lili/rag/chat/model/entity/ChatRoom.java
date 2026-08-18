package com.lili.rag.chat.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 群组聊天室实体，映射 chat_rooms 表。
 *
 * <p>每个群组建立后自动创建一个聊天室，与群组一对一。聊天室成员直接复用群组成员
 * （group_memberships），无需单独维护成员关系；AI 机器人「厘里」为虚拟参与者。</p>
 */
@TableName("chat_rooms")
@Data
public class ChatRoom {

    /** 主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联群组 ID */
    private Long groupId;

    /** 聊天室名称，默认同群组名 */
    private String name;

    /** 是否启用 AI 机器人（厘里） */
    private Boolean botEnabled;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;
}
