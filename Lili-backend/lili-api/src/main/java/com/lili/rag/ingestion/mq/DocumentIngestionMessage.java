package com.lili.rag.ingestion.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 文档摄入消息载体。
 * <p>由上传/删除流程在事务提交后发布到 RabbitMQ，供摄入消费者异步执行 ETL。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DocumentIngestionMessage implements Serializable {

    /** 文档 ID */
    private Long documentId;

    /** 文档所属群组 ID */
    private Long groupId;
}
