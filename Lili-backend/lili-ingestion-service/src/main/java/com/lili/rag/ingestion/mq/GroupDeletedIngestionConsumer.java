package com.lili.rag.ingestion.mq;

import com.lili.rag.api.mq.LiliMqTopology;
import com.lili.rag.api.mq.GroupDeletedMessage;
import com.lili.rag.engine.elasticsearch.ElasticsearchChunkIndexService;
import com.lili.rag.ingestion.mapper.DocumentChunkMapper;
import com.lili.rag.ingestion.mapper.IngestionJobMapper;
import com.lili.rag.ingestion.model.entity.DocumentChunkEntity;
import com.lili.rag.ingestion.model.entity.IngestionJobEntity;
import com.lili.rag.ingestion.vector.VectorIngestionService;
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

import java.util.List;

/**
 * 群组删除事件的 ingestion 侧消费者。
 *
 * <h3>清理范围</h3>
 * <ul>
 *   <li>Milvus 向量集合中该群组全部文档的向量；</li>
 *   <li>Elasticsearch 中对应的切片索引；</li>
 *   <li>{@code document_chunks} 与 {@code ingestion_jobs} 数据行。</li>
 * </ul>
 *
 * <h3>为什么要先反查 documentId</h3>
 * <p>
 * 事件只带 groupId，而 Milvus / ES 的删除接口是 documentId 维度的。
 * 这里先从本服务自己的 {@code document_chunks} 表取出去重后的文档集合，
 * 再逐个清理外部索引 —— 全程不需要访问 knowledge 的 {@code documents} 表。
 * </p>
 *
 * <h3>顺序与幂等</h3>
 * <p>
 * 必须「先清外部索引，再删 DB 行」：一旦 DB 行先删掉，就再也查不到 documentId，
 * 向量与 ES 会永久变成孤儿。外部索引删除失败只告警不抛异常，
 * 单个文档的失败不阻塞整批；重复投递时删除操作天然幂等。
 * </p>
 */
@Slf4j
@Component
public class GroupDeletedIngestionConsumer {

    private final DocumentChunkMapper documentChunkMapper;
    private final IngestionJobMapper ingestionJobMapper;
    private final VectorIngestionService vectorIngestionService;
    private final ElasticsearchChunkIndexService elasticsearchChunkIndexService;

    public GroupDeletedIngestionConsumer(DocumentChunkMapper documentChunkMapper,
                                         IngestionJobMapper ingestionJobMapper,
                                         VectorIngestionService vectorIngestionService,
                                         ElasticsearchChunkIndexService elasticsearchChunkIndexService) {
        this.documentChunkMapper = documentChunkMapper;
        this.ingestionJobMapper = ingestionJobMapper;
        this.vectorIngestionService = vectorIngestionService;
        this.elasticsearchChunkIndexService = elasticsearchChunkIndexService;
    }

    /** ingestion 侧的广播队列 */
    @Bean
    public Queue groupDeletedIngestionQueue() {
        return QueueBuilder.durable(LiliMqTopology.GROUP_DELETED_QUEUE_INGESTION).build();
    }

    /** 绑定到群组删除 fanout 交换机 */
    @Bean
    public Binding groupDeletedIngestionBinding(Queue groupDeletedIngestionQueue,
                                                FanoutExchange liliGroupDeletedExchange) {
        return BindingBuilder.bind(groupDeletedIngestionQueue).to(liliGroupDeletedExchange);
    }

    /**
     * 消费群组删除事件，清理切片、向量与 ES 索引。
     *
     * @param message 群组删除事件
     */
    @RabbitListener(queues = LiliMqTopology.GROUP_DELETED_QUEUE_INGESTION,
            containerFactory = "ingestionListenerContainerFactory")
    @Transactional
    public void onGroupDeleted(GroupDeletedMessage message) {
        Long groupId = message == null ? null : message.getGroupId();
        if (groupId == null || groupId <= 0) {
            log.warn("忽略非法的群组删除事件: {}", message);
            return;
        }
        log.info("ingestion 开始清理群组数据: groupId={}, eventId={}", groupId, message.getEventId());

        List<Long> documentIds = documentChunkMapper.selectDistinctDocumentIdsByGroupId(groupId);
        for (Long documentId : documentIds) {
            if (documentId == null) {
                continue;
            }
            safePurgeVectors(documentId);
            safePurgeEsIndex(documentId);
        }

        int removedChunks = documentChunkMapper.delete(new LambdaQueryWrapper<DocumentChunkEntity>()
                .eq(DocumentChunkEntity::getGroupId, groupId));
        int removedJobs = ingestionJobMapper.delete(new LambdaQueryWrapper<IngestionJobEntity>()
                .eq(IngestionJobEntity::getGroupId, groupId));

        log.info("ingestion 群组数据清理完成: groupId={}, documents={}, chunks={}, jobs={}",
                groupId, documentIds.size(), removedChunks, removedJobs);
    }

    /** 删除文档向量；失败仅告警（DB 行仍会清理，残留向量因文档不可见而无法被检索命中） */
    private void safePurgeVectors(Long documentId) {
        try {
            vectorIngestionService.deleteDocumentVectors(documentId);
        } catch (RuntimeException ex) {
            log.warn("清理向量失败（需人工补偿）: documentId={}, reason={}", documentId, ex.getMessage());
        }
    }

    /** 删除 ES 切片索引；失败仅告警 */
    private void safePurgeEsIndex(Long documentId) {
        try {
            elasticsearchChunkIndexService.deleteDocumentChunks(documentId);
        } catch (RuntimeException ex) {
            log.warn("清理 ES 索引失败（需人工补偿）: documentId={}, reason={}", documentId, ex.getMessage());
        }
    }
}
