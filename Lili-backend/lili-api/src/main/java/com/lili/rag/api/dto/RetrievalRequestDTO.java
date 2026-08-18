package com.lili.rag.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 混合检索请求（qa-service -> retrieval-service）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalRequestDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 用户原始问题 */
    private String question;

    /** 目标群组 */
    private Long groupId;

    /**
     * 发起检索的用户 ID。
     * <p>检索服务据此做文档级权限过滤；不信任调用方声明的权限结论，只信任用户身份。</p>
     */
    private Long userId;

    /** 期望返回的证据条数 */
    private Integer topK;
}
