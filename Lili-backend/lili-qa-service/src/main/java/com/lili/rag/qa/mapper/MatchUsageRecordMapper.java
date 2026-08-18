package com.lili.rag.qa.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lili.rag.qa.model.entity.MatchUsageRecordEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 检索匹配度记录 Mapper（qa 服务本地镜像，写入共享表 match_usage_records）。
 */
@Mapper
public interface MatchUsageRecordMapper extends BaseMapper<MatchUsageRecordEntity> {
}
