package com.lili.rag.metrics.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 检索匹配度记录实体类（metrics-service 读取侧镜像，表 match_usage_records）。
 */
@Data
@TableName("match_usage_records")
public class MatchUsageRecordEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long groupId;
    private Integer questionLength;
    private Integer topK;
    private Integer evidenceCount;
    private String evidenceLevel;
    private Boolean recallHit;
    private Double topScore;
    private Double avgScore;
    private Double minScore;
    private Integer bothSourceCount;
    private Integer vectorCount;
    private Integer keywordCount;
    private Long latencyMs;
    private LocalDateTime createdAt;
}
