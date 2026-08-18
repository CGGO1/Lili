package com.lili.rag.api.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 文档处理完成（READY）事件：触发知识图谱自动生成。
 * <p>
 * ingestion-service 在文档 ETL 完成、状态置为 READY 后异步发布本事件，
 * graph-service 幂等消费并对该文档全文做 LLM 抽取、生成以其文件名命名的图谱。
 * </p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DocumentReadyMessage implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 已就绪的文档 ID（对应 documents 表主键） */
    private Long documentId;

    /** 文档所属协作小组 ID（对应 groups 表主键） */
    private Long groupId;
}
