package com.lili.rag.graph.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lili.rag.ingestion.model.entity.DocumentChunkEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 只读 Mapper：从同库 {@code document_chunks} 表按文档拼接全文，供图谱抽取使用。
 * graph-service 与业务库共享 {@code lili_db}，无需跨服务调用。
 */
@Mapper
public interface DocumentChunkReadMapper extends BaseMapper<DocumentChunkEntity> {
}
