package com.lili.rag.metrics.mapper;

import com.lili.rag.metrics.model.entity.MatchUsageRecordEntity;
import com.lili.rag.metrics.monitor.model.vo.MatchLevelStatVO;
import com.lili.rag.metrics.monitor.model.vo.MatchLowMatchVO;
import com.lili.rag.metrics.monitor.model.vo.MatchScoreBucketVO;
import com.lili.rag.metrics.monitor.model.vo.MatchSummaryVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface MatchUsageRecordMapper extends com.baomidou.mybatisplus.core.mapper.BaseMapper<MatchUsageRecordEntity> {

    /** 检索匹配度汇总（按时间窗口） */
    MatchSummaryVO selectMatchSummary(@Param("since") LocalDateTime since);

    /** 证据充分度等级分布（按时间窗口） */
    List<MatchLevelStatVO> selectEvidenceLevelStats(@Param("since") LocalDateTime since);

    /** 匹配分数区间分布（按每次检索 avg_score 落入区间计数） */
    MatchScoreBucketVO selectMatchScoreBuckets(@Param("since") LocalDateTime since);

    /** 近期低匹配度记录（召回未命中或最高分 < 0.5，最多 limit 条） */
    List<MatchLowMatchVO> selectRecentLowMatch(
            @Param("since") LocalDateTime since,
            @Param("limit") int limit
    );
}
