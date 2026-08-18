package com.lili.rag.graph.mq;

import com.lili.rag.api.mq.DocumentReadyMessage;
import com.lili.rag.api.mq.LiliMqTopology;
import com.lili.rag.graph.service.GraphService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 文档就绪事件的 graph 侧消费者：自动生成该文档的知识图谱。
 * <p>
 * ingestion-service 在文档 ETL 置为 READY 后发布 {@link DocumentReadyMessage}，
 * 这里消费后调用 {@link GraphService#extractDocument} 对该文档全文做 LLM 抽取，
 * 生成以文件名命名的图谱（按 groupId + documentId 隔离）。
 * 全程失败只告警不抛异常，避免消息无限重投阻塞主队列。
 * </p>
 */
@Component
public class GraphDocumentReadyConsumer {

    private static final Logger log = LoggerFactory.getLogger(GraphDocumentReadyConsumer.class);

    private final GraphService graphService;

    public GraphDocumentReadyConsumer(GraphService graphService) {
        this.graphService = graphService;
    }

    /** graph 侧的文档就绪队列 */
    @Bean
    public Queue documentReadyGraphQueue() {
        return QueueBuilder.durable(LiliMqTopology.DOCUMENT_READY_QUEUE_GRAPH).build();
    }

    /** 绑定到文档就绪 topic 交换机（路由键 document.ready） */
    @Bean
    public Binding documentReadyGraphBinding(Queue documentReadyGraphQueue,
                                             TopicExchange liliDocumentReadyExchange) {
        return BindingBuilder.bind(documentReadyGraphQueue)
                .to(liliDocumentReadyExchange)
                .with(LiliMqTopology.DOCUMENT_READY_ROUTING_KEY);
    }

    /**
     * 消费文档就绪事件，自动生成图谱。
     *
     * @param message 文档就绪事件
     */
    @RabbitListener(queues = LiliMqTopology.DOCUMENT_READY_QUEUE_GRAPH,
            containerFactory = "ingestionListenerContainerFactory")
    public void onDocumentReady(DocumentReadyMessage message) {
        if (message == null || message.getDocumentId() == null) {
            log.warn("收到空文档就绪消息，忽略");
            return;
        }
        Long docId = message.getDocumentId();
        Long groupId = message.getGroupId();
        log.info("收到文档就绪事件，自动生成图谱: documentId={}, groupId={}", docId, groupId);
        try {
            graphService.extractDocument(docId, groupId);
            log.info("文档图谱自动生成完成: documentId={}, groupId={}", docId, groupId);
        } catch (Exception e) {
            // 不抛出：图谱缺失属于可降级问题，抛异常只会导致消息无限重投。
            // 用户仍可在文档列表 / 群组页手动触发生成。
            log.error("文档图谱自动生成失败（可手动重试）: documentId={}, groupId={}, reason={}",
                    docId, groupId, e.getMessage(), e);
        }
    }
}
