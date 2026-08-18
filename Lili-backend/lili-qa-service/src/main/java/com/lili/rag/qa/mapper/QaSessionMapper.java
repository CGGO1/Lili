package com.lili.rag.qa.mapper;

import com.lili.rag.qa.model.entity.QaSessionEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/** QA 会话数据访问接口。 */
@Mapper
public interface QaSessionMapper {

    /** 插入新会话。 */
    int insert(QaSessionEntity entity);

    /** 查询指定用户的会话列表，按最后消息时间降序。 */
    List<QaSessionEntity> selectByUserIdOrderByLastMessageAtDesc(@Param("userId") Long userId);

    /** 根据 ID 和用户 ID 查询会话（校验归属）。 */
    QaSessionEntity selectByIdAndUserId(
            @Param("sessionId") Long sessionId,
            @Param("userId") Long userId
    );

    /** 更新会话标题。 */
    int updateTitle(
            @Param("sessionId") Long sessionId,
            @Param("userId") Long userId,
            @Param("title") String title,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    /** 更新会话最后消息时间。 */
    int updateLastMessageAt(
            @Param("sessionId") Long sessionId,
            @Param("userId") Long userId,
            @Param("lastMessageAt") LocalDateTime lastMessageAt
    );

    /** 根据 ID 和用户 ID 删除会话（级联删除 qa_records）。 */
    int deleteByIdAndUserId(
            @Param("sessionId") Long sessionId,
            @Param("userId") Long userId
    );

    /** 删除指定群组的全部会话记录（级联删除 qa_records）。 */
    int deleteByGroupId(@Param("groupId") Long groupId);
}
