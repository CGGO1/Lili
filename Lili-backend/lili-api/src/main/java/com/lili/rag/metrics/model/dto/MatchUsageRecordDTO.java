package com.lili.rag.metrics.model.dto;

import lombok.Builder;
import lombok.Data;

/**
 * 检索匹配度记录数据传输对象。
 * <p>用于 qa-service 在检索完成后上报匹配质量，最终转换为实体类持久化。</p>
 */
@Data
@Builder
public class MatchUsageRecordDTO {

    /** 知识库组 ID */
    private Long groupId;

    /** 问题长度（字符数） */
    @Builder.Default
    private Integer questionLength = 0;

    /** 检索返回的候选数（topK） */
    @Builder.Default
    private Integer topK = 0;

    /** 召回证据条数（进入上下文的文档数） */
    @Builder.Default
    private Integer evidenceCount = 0;

    /** 证据充分度等级：NONE / WEAK / PARTIAL / SUFFICIENT */
    private String evidenceLevel;

    /** 是否召回命中（evidenceCount > 0） */
    @Builder.Default
    private Boolean recallHit = false;

    /** 归一化匹配分数：最高分 */
    private Double topScore;

    /** 归一化匹配分数：平均分 */
    private Double avgScore;

    /** 归一化匹配分数：最低分 */
    private Double minScore;

    /** 来源为双通道融合（BOTH）的证据条数 */
    @Builder.Default
    private Integer bothSourceCount = 0;

    /** 来源为纯向量（VECTOR）的证据条数 */
    @Builder.Default
    private Integer vectorCount = 0;

    /** 来源为纯关键词（KEYWORD）的证据条数 */
    @Builder.Default
    private Integer keywordCount = 0;

    /** 本次检索耗时（毫秒） */
    private Long latencyMs;
}
