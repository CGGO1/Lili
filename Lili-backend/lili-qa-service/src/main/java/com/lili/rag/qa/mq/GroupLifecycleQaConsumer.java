package com.lili.rag.qa.mq;

import com.lili.rag.api.mq.LiliMqTopology;
import com.lili.rag.api.mq.GroupCreatedMessage;
import com.lili.rag.api.mq.GroupDeletedMessage;
import com.lili.rag.assistant.mapper.AssistantGroupMemoryMapper;
import com.lili.rag.assistant.mapper.AssistantMessageMapper;
import com.lili.rag.chat.mapper.ChatMessageMapper;
import com.lili.rag.chat.mapper.ChatRoomMapper;
import com.lili.rag.chat.model.entity.ChatMessage;
import com.lili.rag.chat.model.entity.ChatRoom;
import com.lili.rag.chat.service.ChatRoomService;
import com.lili.rag.qa.mapper.QaRecordMapper;
import com.lili.rag.qa.mapper.QaSessionMapper;
import com.lili.rag.qa.model.entity.QaRecordEntity;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 群组生命周期事件的 qa 侧消费者。
 *
 * <h3>建群事件</h3>
 * <p>
 * 补建群组聊天室。{@code ensureChatRoom} 本身是「存在即跳过」，天然幂等。
 * </p>
 *
 * <h3>删群事件</h3>
 * <p>清理 qa 属主的五张表：</p>
 * <ul>
 *   <li>{@code qa_records} —— 问答记录（引用快照随外键级联清理）；</li>
 *   <li>{@code qa_sessions} —— 问答会话；</li>
 *   <li>{@code assistant_messages} —— 助手消息；</li>
 *   <li>{@code chat_messages} / {@code chat_rooms} —— 群聊记录与聊天室。</li>
 * </ul>
 * <p>
 * 聊天室与消息原本对 {@code groups} 设有 {@code ON DELETE CASCADE}，
 * 但拆分后各服务库表可能独立部署，不能再依赖跨库外键，因此改为显式删除。
 * </p>
 */
@Slf4j
@Component
public class GroupLifecycleQaConsumer {

    private final ChatRoomService chatRoomService;
    private final QaRecordMapper qaRecordMapper;
    private final QaSessionMapper qaSessionMapper;
    private final AssistantMessageMapper assistantMessageMapper;
    private final AssistantGroupMemoryMapper assistantGroupMemoryMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final ChatRoomMapper chatRoomMapper;

    public GroupLifecycleQaConsumer(ChatRoomService chatRoomService,
                                    QaRecordMapper qaRecordMapper,
                                    QaSessionMapper qaSessionMapper,
                                    AssistantMessageMapper assistantMessageMapper,
                                    AssistantGroupMemoryMapper assistantGroupMemoryMapper,
                                    ChatMessageMapper chatMessageMapper,
                                    ChatRoomMapper chatRoomMapper) {
        this.chatRoomService = chatRoomService;
        this.qaRecordMapper = qaRecordMapper;
        this.qaSessionMapper = qaSessionMapper;
        this.assistantMessageMapper = assistantMessageMapper;
        this.assistantGroupMemoryMapper = assistantGroupMemoryMapper;
        this.chatMessageMapper = chatMessageMapper;
        this.chatRoomMapper = chatRoomMapper;
    }

    // ==================== 队列与绑定 ====================

    /** 建群广播队列 */
    @Bean
    public Queue groupCreatedQaQueue() {
        return QueueBuilder.durable(LiliMqTopology.GROUP_CREATED_QUEUE_QA).build();
    }

    /** 绑定建群 fanout 交换机 */
    @Bean
    public Binding groupCreatedQaBinding(Queue groupCreatedQaQueue,
                                         FanoutExchange liliGroupCreatedExchange) {
        return BindingBuilder.bind(groupCreatedQaQueue).to(liliGroupCreatedExchange);
    }

    /** 删群广播队列 */
    @Bean
    public Queue groupDeletedQaQueue() {
        return QueueBuilder.durable(LiliMqTopology.GROUP_DELETED_QUEUE_QA).build();
    }

    /** 绑定删群 fanout 交换机 */
    @Bean
    public Binding groupDeletedQaBinding(Queue groupDeletedQaQueue,
                                         FanoutExchange liliGroupDeletedExchange) {
        return BindingBuilder.bind(groupDeletedQaQueue).to(liliGroupDeletedExchange);
    }

    // ==================== 消费逻辑 ====================

    /**
     * 消费建群事件，补建聊天室。
     *
     * @param message 建群事件
     */
    @RabbitListener(queues = LiliMqTopology.GROUP_CREATED_QUEUE_QA,
            containerFactory = "ingestionListenerContainerFactory")
    public void onGroupCreated(GroupCreatedMessage message) {
        Long groupId = message == null ? null : message.getGroupId();
        if (groupId == null || groupId <= 0) {
            log.warn("忽略非法的群组创建事件: {}", message);
            return;
        }
        String groupName = StringUtils.hasText(message.getGroupName())
                ? message.getGroupName()
                : ("群组-" + groupId);
        try {
            chatRoomService.ensureChatRoom(groupId, groupName);
            log.info("qa 已确保群组聊天室存在: groupId={}, eventId={}", groupId, message.getEventId());
        } catch (RuntimeException ex) {
            // 不抛出：聊天室缺失属于可降级问题，抛异常只会导致消息无限重投。
            // 后续用户进入群聊时仍可由业务侧懒补。
            log.error("补建群组聊天室失败: groupId={}, reason={}", groupId, ex.getMessage(), ex);
        }
    }

    /**
     * 消费删群事件，清理 qa 名下的全部数据。
     *
     * @param message 删群事件
     */
    @RabbitListener(queues = LiliMqTopology.GROUP_DELETED_QUEUE_QA,
            containerFactory = "ingestionListenerContainerFactory")
    @Transactional
    public void onGroupDeleted(GroupDeletedMessage message) {
        Long groupId = message == null ? null : message.getGroupId();
        if (groupId == null || groupId <= 0) {
            log.warn("忽略非法的群组删除事件: {}", message);
            return;
        }
        log.info("qa 开始清理群组数据: groupId={}, eventId={}", groupId, message.getEventId());

        int removedRecords = qaRecordMapper.delete(new LambdaQueryWrapper<QaRecordEntity>()
                .eq(QaRecordEntity::getGroupId, groupId));
        int removedSessions = qaSessionMapper.deleteByGroupId(groupId);
        int removedAssistantMessages = assistantMessageMapper.deleteByGroupId(groupId);
        int removedGroupMemories = assistantGroupMemoryMapper.softDeleteByGroupId(groupId);
        int removedChatMessages = chatMessageMapper.delete(
                new LambdaQueryWrapper<ChatMessage>().eq(ChatMessage::getGroupId, groupId));
        int removedChatRooms = chatRoomMapper.delete(
                new LambdaQueryWrapper<ChatRoom>().eq(ChatRoom::getGroupId, groupId));

        log.info("qa 群组数据清理完成: groupId={}, qaRecords={}, qaSessions={}, assistantMessages={}, "
                        + "groupMemories={}, chatMessages={}, chatRooms={}",
                groupId, removedRecords, removedSessions, removedAssistantMessages,
                removedGroupMemories, removedChatMessages, removedChatRooms);
    }
}
