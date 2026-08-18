package com.lili.rag.document.mq;

import com.lili.rag.api.mq.LiliMqTopology;
import com.lili.rag.api.mq.GroupDeletedMessage;
import com.lili.rag.document.mapper.DocumentMapper;
import com.lili.rag.document.mapper.DocumentUploadChunkMapper;
import com.lili.rag.document.mapper.DocumentUploadSessionMapper;
import com.lili.rag.document.model.entity.DocumentEntity;
import com.lili.rag.document.model.entity.DocumentUploadSessionEntity;
import com.lili.rag.engine.storage.ObjectStorageService;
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

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 群组删除事件的 knowledge 侧消费者。
 *
 * <h3>清理范围（严格限于 knowledge 属主的数据）</h3>
 * <ul>
 *   <li>{@code documents} —— 文档元数据（{@code document_permissions} 由外键级联清理）；</li>
 *   <li>{@code document_upload_sessions} / {@code document_upload_chunks} —— 分片上传残留；</li>
 *   <li>MinIO 对象 —— 原始文件与分片合并产物。</li>
 * </ul>
 * <p>
 * 切片、向量与 ES 索引<b>不在此处清理</b>：它们归 ingestion-service 属主，
 * 由该服务消费同一条广播事件后自行处理。这正是拆分要达到的效果——
 * 每个服务只认识自己的表。
 * </p>
 *
 * <h3>幂等性</h3>
 * <p>
 * 所有操作都是「按 groupId 删除」，重复投递时第二次删除影响 0 行；
 * 对象存储删除失败只告警不抛异常，避免因 MinIO 抖动导致消息无限重投。
 * </p>
 */
@Slf4j
@Component
public class GroupDeletedKnowledgeConsumer {

    private final DocumentMapper documentMapper;
    private final DocumentUploadSessionMapper documentUploadSessionMapper;
    private final DocumentUploadChunkMapper documentUploadChunkMapper;
    private final ObjectStorageService objectStorageService;

    public GroupDeletedKnowledgeConsumer(DocumentMapper documentMapper,
                                         DocumentUploadSessionMapper documentUploadSessionMapper,
                                         DocumentUploadChunkMapper documentUploadChunkMapper,
                                         ObjectStorageService objectStorageService) {
        this.documentMapper = documentMapper;
        this.documentUploadSessionMapper = documentUploadSessionMapper;
        this.documentUploadChunkMapper = documentUploadChunkMapper;
        this.objectStorageService = objectStorageService;
    }

    /** knowledge 侧的广播队列 */
    @Bean
    public Queue groupDeletedKnowledgeQueue() {
        return QueueBuilder.durable(LiliMqTopology.GROUP_DELETED_QUEUE_KNOWLEDGE).build();
    }

    /** 绑定到群组删除 fanout 交换机（fanout 忽略路由键） */
    @Bean
    public Binding groupDeletedKnowledgeBinding(Queue groupDeletedKnowledgeQueue,
                                                FanoutExchange liliGroupDeletedExchange) {
        return BindingBuilder.bind(groupDeletedKnowledgeQueue).to(liliGroupDeletedExchange);
    }

    /**
     * 消费群组删除事件，清理 knowledge 名下的全部数据。
     *
     * @param message 群组删除事件
     */
    @RabbitListener(queues = LiliMqTopology.GROUP_DELETED_QUEUE_KNOWLEDGE,
            containerFactory = "ingestionListenerContainerFactory")
    @Transactional
    public void onGroupDeleted(GroupDeletedMessage message) {
        Long groupId = message == null ? null : message.getGroupId();
        if (groupId == null || groupId <= 0) {
            log.warn("忽略非法的群组删除事件: {}", message);
            return;
        }
        log.info("knowledge 开始清理群组数据: groupId={}, eventId={}", groupId, message.getEventId());

        Set<String> deletedObjects = new HashSet<>();

        // 1) 原始文件对象：仅当该对象未被其它群组的活跃文档引用时才真正删除（秒传场景下多群共享同一对象）
        List<DocumentEntity> documents = documentMapper.selectList(
                new LambdaQueryWrapper<DocumentEntity>().eq(DocumentEntity::getGroupId, groupId));
        for (DocumentEntity doc : documents) {
            String bucket = doc.getStorageBucket();
            String key = doc.getStorageObjectKey();
            if (bucket == null || key == null || !deletedObjects.add(bucket + "/" + key)) {
                continue;
            }
            long refsOutsideGroup =
                    documentMapper.countActiveDocumentsByStorageKeyExcludingGroup(bucket, key, groupId);
            if (refsOutsideGroup == 0) {
                safeDeleteObject(bucket, key);
            }
        }

        // 2) 分片上传残留：先删分片行，再删合并产物对象，最后删会话行
        documentUploadChunkMapper.deleteByGroupId(groupId);
        List<DocumentUploadSessionEntity> sessions = documentUploadSessionMapper.selectList(
                new LambdaQueryWrapper<DocumentUploadSessionEntity>()
                        .eq(DocumentUploadSessionEntity::getGroupId, groupId));
        for (DocumentUploadSessionEntity session : sessions) {
            String bucket = session.getStorageBucket();
            String key = session.getMergedObjectKey();
            if (bucket != null && key != null && deletedObjects.add(bucket + "/" + key)) {
                safeDeleteObject(bucket, key);
            }
        }
        documentUploadSessionMapper.delete(new LambdaQueryWrapper<DocumentUploadSessionEntity>()
                .eq(DocumentUploadSessionEntity::getGroupId, groupId));

        // 3) 文档元数据（document_permissions 通过外键 ON DELETE CASCADE 一并清理）
        int removedDocuments = documentMapper.delete(new LambdaQueryWrapper<DocumentEntity>()
                .eq(DocumentEntity::getGroupId, groupId));

        log.info("knowledge 群组数据清理完成: groupId={}, documents={}, uploadSessions={}, objects={}",
                groupId, removedDocuments, sessions.size(), deletedObjects.size());
    }

    /** 删除对象存储文件；失败仅告警不中断（DB 已清理，可由对账任务补偿） */
    private void safeDeleteObject(String bucket, String key) {
        try {
            objectStorageService.deleteObject(bucket, key);
        } catch (RuntimeException storageException) {
            log.warn("删除对象存储文件失败（需人工补偿）: bucket={}, key={}, reason={}",
                    bucket, key, storageException.getMessage());
        }
    }
}
