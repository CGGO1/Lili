package com.lili.rag.metrics.mapper;

import com.lili.rag.metrics.model.entity.AgentUsageRecordEntity;
import com.lili.rag.metrics.monitor.model.vo.AgentFailureVO;
import com.lili.rag.metrics.monitor.model.vo.AgentSummaryVO;
import com.lili.rag.metrics.monitor.model.vo.AgentToolModeStatVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface AgentUsageRecordMapper extends com.baomidou.mybatisplus.core.mapper.BaseMapper<AgentUsageRecordEntity> {

    /** 全部调用汇总（按时间窗口） */
    AgentSummaryVO selectAgentSummary(@Param("since") LocalDateTime since);

    /** 按工具模式分组统计（按时间窗口） */
    List<AgentToolModeStatVO> selectAgentByToolMode(@Param("since") LocalDateTime since);

    /** 近期失败记录（按时间窗口，最多 limit 条） */
    List<AgentFailureVO> selectRecentAgentFailures(
            @Param("since") LocalDateTime since,
            @Param("limit") int limit
    );
}
