package com.lili.rag.api.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Map;

/**
 * 可跨网络传输的证据片段。
 * <p>
 * Spring AI 的 {@code org.springframework.ai.document.Document} 携带 embedding、media
 * 等字段，直接序列化既臃肿又容易在版本升级时崩掉反序列化。
 * 因此在服务边界上改用本 DTO，只传检索真正需要的四个要素。
 * </p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EvidenceDocumentDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 切片 ID */
    private String id;

    /** 证据正文 */
    private String text;

    /** 元数据：documentId / chunkIndex / title / score 等 */
    private Map<String, Object> metadata;

    /** 最终排序分值 */
    private Double score;
}
