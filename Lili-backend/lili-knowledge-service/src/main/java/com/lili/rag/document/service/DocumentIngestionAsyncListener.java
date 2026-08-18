package com.lili.rag.document.service;

import com.lili.rag.common.enums.DocumentStatus;
import com.lili.rag.document.mapper.DocumentMapper;
import com.lili.rag.document.model.entity.DocumentEntity;
import com.lili.rag.api.mq.LiliMqTopology;
import com.lili.rag.ingestion.mq.DocumentIngestionMessage;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;

/**
 * 文档摄入事件监听器（RabbitMQ 生产者侧）。
 *
 * <p>监听 {@link DocumentIngestionRequestedEvent} 事件，在数据库事务<b>提交后</b>
 * 将摄入消息发布到 RabbitMQ 队列，由 {@code DocumentIngestionConsumer} 异步消费执行 ETL。
 * 使用 {@link TransactionalEventListener} 的 AFTER_COMMIT 阶段确保只有在数据库事务
 * 成功提交后才触发，避免“事务回滚但消息已发出”导致孤儿任务。
 * </p>
 *
 * <p>发布失败兜底：若 RabbitMQ 不可用导致发布异常，直接将文档标记为 FAILED，
 * 避免文档永远停留在 PROCESSING 状态。</p>
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
@Component
@Slf4j
public class DocumentIngestionAsyncListener {

    /** 失败原因字段最大长度 */
    private static final int FAILURE_REASON_MAX_LENGTH = 512;

    /** RabbitMQ 模板（JSON 序列化），用于发布摄入消息 */
    private final RabbitTemplate ingestionRabbitTemplate;

    /** 文档 Mapper（发布失败兜底写 FAILED 状态） */
    private final DocumentMapper documentMapper;

    public DocumentIngestionAsyncListener(
            @Qualifier("ingestionRabbitTemplate") RabbitTemplate ingestionRabbitTemplate,
            DocumentMapper documentMapper) {
        this.ingestionRabbitTemplate = ingestionRabbitTemplate;
        this.documentMapper = documentMapper;
    }

    /**
     * 事务提交后发布文档摄入消息到 RabbitMQ。
     *
     * @param event 文档摄入请求事件（包含 documentId 和 groupId）
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handle(DocumentIngestionRequestedEvent event) {
        Long documentId = event.documentId();
        Long groupId = event.groupId();
        log.info("事务已提交，发布文档摄入消息到 RabbitMQ: documentId={}, groupId={}", documentId, groupId);
        try {
            DocumentIngestionMessage message = new DocumentIngestionMessage(documentId, groupId);
            ingestionRabbitTemplate.convertAndSend(
                    LiliMqTopology.INGESTION_EXCHANGE,
                    LiliMqTopology.INGESTION_ROUTING_KEY,
                    message);
        } catch (RuntimeException ex) {
            log.error("发布文档摄入消息失败，文档将标记 FAILED 以防停滞: documentId={}, groupId={}, reason={}",
                    documentId, groupId, ex.getMessage(), ex);
            safeMarkDocumentFailed(documentId, groupId, "无法发布到消息队列: " + ex.getMessage());
        }
    }

    /**
     * 兜底将文档状态置为 FAILED，失败只记录日志不再次抛出，避免死循环。
     */
    private void safeMarkDocumentFailed(Long documentId, Long groupId, String failureReason) {
        try {
            int updated = documentMapper.update(null, new LambdaUpdateWrapper<DocumentEntity>()
                    .eq(DocumentEntity::getId, documentId)
                    .eq(DocumentEntity::getGroupId, groupId)
                    .notIn(DocumentEntity::getStatus, DocumentStatus.READY.name(), DocumentStatus.FAILED.name())
                    .set(DocumentEntity::getStatus, DocumentStatus.FAILED.name())
                    .set(DocumentEntity::getFailureReason, truncateFailureReason(failureReason))
                    .set(DocumentEntity::getProcessedAt, LocalDateTime.now()));
            if (updated > 0) {
                log.info("兜底 FAILED 状态写入完成: documentId={}, groupId={}, updatedRows={}",
                        documentId, groupId, updated);
            }
        } catch (Exception markEx) {
            log.error("兜底 FAILED 状态写入失败: documentId={}, groupId={}", documentId, groupId, markEx);
        }
    }

    private String truncateFailureReason(String failureReason) {
        if (failureReason == null || failureReason.isBlank()) {
            return "文档处理失败";
        }
        return failureReason.length() <= FAILURE_REASON_MAX_LENGTH
                ? failureReason
                : failureReason.substring(0, FAILURE_REASON_MAX_LENGTH);
    }
}
