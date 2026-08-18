package com.lili.rag.group.mq;

import com.lili.rag.api.mq.LiliMqTopology;
import com.lili.rag.api.mq.GroupCreatedMessage;
import com.lili.rag.api.mq.GroupDeletedMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.UUID;

/**
 * 群组生命周期事件发布器。
 *
 * <h3>为什么要等事务提交后再发</h3>
 * <p>
 * 群组删除是「先在 identity 本地事务里删掉群组主数据，再让各服务清理自己名下的附属数据」。
 * 如果在事务内直接 {@code convertAndSend}，一旦事务随后回滚，下游已经收到删除事件并清空了
 * 文档/切片/聊天记录，而群组却还在——这是不可逆的数据丢失。
 * </p>
 * <p>
 * 因此统一挂到 {@link TransactionSynchronization#afterCommit()} 后再投递。
 * 代价是「提交成功但投递失败」时下游会残留孤儿数据；这是可接受的一侧：
 * 孤儿数据可由对账任务补偿，误删数据无法恢复。
 * </p>
 */
@Slf4j
@Component
public class GroupEventPublisher {

    private final RabbitTemplate rabbitTemplate;

    public GroupEventPublisher(@Qualifier("ingestionRabbitTemplate") RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    /**
     * 发布群组创建事件（fanout，qa 据此补建聊天室）。
     *
     * @param groupId     群组 ID
     * @param groupName   群组名称
     * @param ownerUserId 创建人
     */
    public void publishGroupCreated(Long groupId, String groupName, Long ownerUserId) {
        GroupCreatedMessage message = new GroupCreatedMessage(
                groupId, groupName, ownerUserId, Instant.now(), UUID.randomUUID().toString());
        afterCommit(() -> {
            rabbitTemplate.convertAndSend(LiliMqTopology.GROUP_CREATED_EXCHANGE, "", message);
            log.info("已广播群组创建事件: groupId={}, eventId={}", groupId, message.getEventId());
        }, "群组创建事件", groupId);
    }

    /**
     * 发布群组删除事件（fanout，knowledge / ingestion / qa / metrics 各自清理）。
     *
     * @param groupId        群组 ID
     * @param operatorUserId 操作人
     */
    public void publishGroupDeleted(Long groupId, Long operatorUserId) {
        GroupDeletedMessage message = new GroupDeletedMessage(
                groupId, operatorUserId, Instant.now(), UUID.randomUUID().toString());
        afterCommit(() -> {
            rabbitTemplate.convertAndSend(LiliMqTopology.GROUP_DELETED_EXCHANGE, "", message);
            log.info("已广播群组删除事件: groupId={}, eventId={}", groupId, message.getEventId());
        }, "群组删除事件", groupId);
    }

    /**
     * 在当前事务提交后执行投递；若当前不在事务中则立即执行。
     * <p>投递异常只记录不抛出——事务已提交，此时抛异常既回滚不了，还会污染调用方的返回值。</p>
     */
    private void afterCommit(Runnable action, String eventName, Long groupId) {
        Runnable guarded = () -> {
            try {
                action.run();
            } catch (RuntimeException ex) {
                log.error("{}投递失败，下游可能残留孤儿数据，需人工或对账任务补偿: groupId={}, reason={}",
                        eventName, groupId, ex.getMessage(), ex);
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            guarded.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                guarded.run();
            }
        });
    }
}
