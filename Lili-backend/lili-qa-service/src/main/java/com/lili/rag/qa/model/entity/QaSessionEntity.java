package com.lili.rag.qa.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** QA 会话实体，对应 qa_sessions 表。 */
@Data
@TableName("qa_sessions")
public class QaSessionEntity {

    /** 会话主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所属用户 ID。 */
    private Long userId;
    /** 关联知识库群组 ID。 */
    private Long groupId;
    /** 会话标题。 */
    private String title;
    /** 会话状态。 */
    private String status;
    /** 最后消息时间。 */
    private LocalDateTime lastMessageAt;
    /** 创建时间。 */
    private LocalDateTime createdAt;
    /** 更新时间。 */
    private LocalDateTime updatedAt;
}
