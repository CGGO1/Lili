package com.lili.rag.qa.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 检索匹配度记录实体类（qa 服务本地镜像，写入共享表 match_usage_records）。
 * <p>与 metrics-service 共用同一张表，供监控中心的匹配度监控聚合展示。</p>
 */
@Data
@TableName("match_usage_records")
public class MatchUsageRecordEntity {

    /** 记录主键 ID，自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 知识库组 ID */
    private Long groupId;

    /** 问题长度（字符数） */
    private Integer questionLength;

    /** 检索返回的候选数（topK） */
    private Integer topK;

    /** 召回证据条数 */
    private Integer evidenceCount;

    /** 证据充分度等级：NONE / WEAK / PARTIAL / SUFFICIENT */
    private String evidenceLevel;

    /** 是否召回命中 */
    private Boolean recallHit;

    /** 归一化匹配分数：最高分 */
    private Double topScore;

    /** 归一化匹配分数：平均分 */
    private Double avgScore;

    /** 归一化匹配分数：最低分 */
    private Double minScore;

    /** 来源为双通道融合（BOTH）的证据条数 */
    private Integer bothSourceCount;

    /** 来源为纯向量（VECTOR）的证据条数 */
    private Integer vectorCount;

    /** 来源为纯关键词（KEYWORD）的证据条数 */
    private Integer keywordCount;

    /** 本次检索耗时（毫秒） */
    private Long latencyMs;

    /** 记录创建时间 */
    private LocalDateTime createdAt;
}
