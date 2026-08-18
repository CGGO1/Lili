package com.lili.rag.ingestion.mq;

import com.lili.rag.ingestion.service.DocumentIngestionAsyncService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * 文档摄入消息消费者。
 * <p>
 * 监听 {@link DocumentIngestionMqConfig#QUEUE}，异步执行文档 ETL 流水线。
 * ETL 内部自带 {@code @Retryable(3 次)} 与 {@code @Recover}（最终失败标记 FAILED），
 * 因此消费侧无需再抛异常，避免消息无限重试。
 * </p>
 */
@Component
@Slf4j
public class DocumentIngestionConsumer {

    /** 异步 ETL 服务 */
    private final DocumentIngestionAsyncService documentIngestionAsyncService;

    public DocumentIngestionConsumer(DocumentIngestionAsyncService documentIngestionAsyncService) {
        this.documentIngestionAsyncService = documentIngestionAsyncService;
    }

    /**
     * 消费文档摄入消息，执行 ETL。
     *
     * @param message 摄入消息（含 documentId / groupId）
     */
    @RabbitListener(queues = DocumentIngestionMqConfig.QUEUE,
            containerFactory = "ingestionListenerContainerFactory")
    public void consume(DocumentIngestionMessage message) {
        Long documentId = message.getDocumentId();
        Long groupId = message.getGroupId();
        log.info("消费文档摄入消息: documentId={}, groupId={}", documentId, groupId);
        try {
            documentIngestionAsyncService.ingestDocument(documentId, groupId);
        } catch (RuntimeException ex) {
            // ingestDocument 内部的 @Recover 已将文档标记为 FAILED；此处仅记录，不抛异常，避免消息死循环。
            log.error("文档摄入消费异常（文档应已标记 FAILED）: documentId={}, groupId={}, reason={}",
                    documentId, groupId, ex.getMessage());
        }
    }
}
