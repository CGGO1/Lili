package com.lili.rag.metrics.mq;

import com.lili.rag.api.mq.LiliMqTopology;
import com.lili.rag.api.mq.GroupDeletedMessage;
import com.lili.rag.metrics.mapper.LlmUsageRecordMapper;
import com.lili.rag.metrics.model.entity.LlmUsageRecordEntity;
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

/**
 * 群组删除事件的 metrics 侧消费者。
 * <p>
 * 清理 {@code llm_usage_records} 中该群组的用量明细。
 * 该表按 group_id 记录且无外键级联，单体时代由 identity 直接删除，
 * 拆分后归还给用量数据的真正属主。
 * </p>
 * <p>
 * 删除是按 groupId 的批量操作，重复投递第二次影响 0 行，天然幂等。
 * </p>
 */
@Slf4j
@Component
public class GroupDeletedMetricsConsumer {

    private final LlmUsageRecordMapper llmUsageRecordMapper;

    public GroupDeletedMetricsConsumer(LlmUsageRecordMapper llmUsageRecordMapper) {
        this.llmUsageRecordMapper = llmUsageRecordMapper;
    }

    /** metrics 侧的广播队列 */
    @Bean
    public Queue groupDeletedMetricsQueue() {
        return QueueBuilder.durable(LiliMqTopology.GROUP_DELETED_QUEUE_METRICS).build();
    }

    /** 绑定到群组删除 fanout 交换机 */
    @Bean
    public Binding groupDeletedMetricsBinding(Queue groupDeletedMetricsQueue,
                                              FanoutExchange liliGroupDeletedExchange) {
        return BindingBuilder.bind(groupDeletedMetricsQueue).to(liliGroupDeletedExchange);
    }

    /**
     * 消费群组删除事件，清理该群组的 LLM 用量记录。
     *
     * @param message 群组删除事件
     */
    @RabbitListener(queues = LiliMqTopology.GROUP_DELETED_QUEUE_METRICS,
            containerFactory = "ingestionListenerContainerFactory")
    public void onGroupDeleted(GroupDeletedMessage message) {
        Long groupId = message == null ? null : message.getGroupId();
        if (groupId == null || groupId <= 0) {
            log.warn("忽略非法的群组删除事件: {}", message);
            return;
        }
        int removed = llmUsageRecordMapper.delete(new LambdaQueryWrapper<LlmUsageRecordEntity>()
                .eq(LlmUsageRecordEntity::getGroupId, groupId));
        log.info("metrics 群组用量记录清理完成: groupId={}, eventId={}, removed={}",
                groupId, message.getEventId(), removed);
    }
}
