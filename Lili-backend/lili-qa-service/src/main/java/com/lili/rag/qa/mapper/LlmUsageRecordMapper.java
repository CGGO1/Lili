package com.lili.rag.qa.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lili.rag.qa.model.entity.LlmUsageRecordEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * LLM 用量记录 Mapper（qa 服务本地镜像，写入共享表 llm_usage_records）。
 */
@Mapper
public interface LlmUsageRecordMapper extends BaseMapper<LlmUsageRecordEntity> {
    // BaseMapper 提供 insert、selectById 等基础方法
}
