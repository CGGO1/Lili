package com.lili.rag.chat.mapper;

import com.lili.rag.chat.model.entity.ChatReadReceipt;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 聊天室消息已读回执 Mapper。
 */
@Mapper
public interface ChatReadReceiptMapper {

    /** 单条消息的已读人数（不含发送者）。 */
    @Select("SELECT COUNT(*) FROM chat_read_receipts WHERE message_id = #{messageId}")
    int countByMessageId(@Param("messageId") Long messageId);

    /** 批量统计多条消息的已读人数，返回 {messageId, cnt} 映射列表。 */
    @Select("<script>" +
            "SELECT message_id AS \"messageId\", COUNT(*) AS \"cnt\" " +
            "FROM chat_read_receipts " +
            "WHERE message_id IN " +
            "(<foreach collection='ids' item='id' separator=','>#{id}</foreach>) " +
            "GROUP BY message_id" +
            "</script>")
    List<Map<String, Object>> countGroupByMessageIds(@Param("ids") List<Long> ids);

    /** 查询某条消息的已读成员用户 ID 列表（按已读时间升序）。 */
    @Select("SELECT user_id FROM chat_read_receipts WHERE message_id = #{messageId} ORDER BY read_at")
    List<Long> selectUserIdsByMessageId(@Param("messageId") Long messageId);

    /** 查询某条消息的已读成员显示名列表（按已读时间升序），用于前端展开「已读详情」。 */
    @Select("SELECT u.display_name FROM chat_read_receipts r " +
            "JOIN users u ON u.id = r.user_id " +
            "WHERE r.message_id = #{messageId} ORDER BY r.read_at")
    List<String> selectReadMemberNames(@Param("messageId") Long messageId);

    /** 幂等写入已读回执：同一用户重复上报由唯一约束忽略。 */
    @Insert("INSERT INTO chat_read_receipts (message_id, user_id, read_at) " +
            "VALUES (#{messageId}, #{userId}, now()) " +
            "ON CONFLICT (message_id, user_id) DO NOTHING")
    void insertIgnore(@Param("messageId") Long messageId, @Param("userId") Long userId);

    /** 删除某条消息的全部回执（消息被撤回时清理）。 */
    @Delete("DELETE FROM chat_read_receipts WHERE message_id = #{messageId}")
    void deleteByMessageId(@Param("messageId") Long messageId);

    /**
     * 批量标记群组中所有未读消息为已读（不含发送者本人）。
     * 使用 INSERT ... SELECT 一次性写入，幂等（唯一约束冲突则忽略）。
     */
    @Insert("INSERT INTO chat_read_receipts (message_id, user_id, read_at) " +
            "SELECT m.id, #{userId}, now() " +
            "FROM chat_messages m " +
            "WHERE m.group_id = #{groupId} " +
            "  AND m.deleted = false " +
            "  AND (m.sender_user_id IS NULL OR m.sender_user_id != #{userId}) " +
            "  AND NOT EXISTS (" +
            "    SELECT 1 FROM chat_read_receipts r " +
            "    WHERE r.message_id = m.id AND r.user_id = #{userId}" +
            "  ) " +
            "ON CONFLICT (message_id, user_id) DO NOTHING")
    void insertAllUnreadByGroup(@Param("groupId") Long groupId, @Param("userId") Long userId);

    /**
     * 统计当前用户在每个群组中的未读消息数。
     * 未读 = 非本人发送、未删除、且没有已读回执的消息。
     * 仅返回有未读消息的群组；无未读记录的群组视为 0。
     */
    @Select("SELECT m.group_id AS \"groupId\", COUNT(*) AS \"cnt\" " +
            "FROM chat_messages m " +
            "JOIN group_memberships gm ON gm.group_id = m.group_id " +
            "JOIN groups g ON g.id = m.group_id AND g.status = 'ACTIVE' " +
            "WHERE gm.user_id = #{userId} " +
            "  AND m.deleted = false " +
            "  AND (m.sender_user_id IS NULL OR m.sender_user_id != #{userId}) " +
            "  AND NOT EXISTS (" +
            "    SELECT 1 FROM chat_read_receipts r " +
            "    WHERE r.message_id = m.id AND r.user_id = #{userId}" +
            "  ) " +
            "GROUP BY m.group_id")
    List<Map<String, Object>> countUnreadGroupByUserId(@Param("userId") Long userId);
}
