package com.lili.rag.qa.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lili.rag.qa.model.entity.AgentUsageRecordEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * Agent 调用运行记录 Mapper（qa 服务本地镜像，写入共享表 agent_usage_records）。
 */
@Mapper
public interface AgentUsageRecordMapper extends BaseMapper<AgentUsageRecordEntity> {
}
