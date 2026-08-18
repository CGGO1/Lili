package com.lili.rag.graph.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lili.rag.document.model.entity.DocumentEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 只读 Mapper：从同库 {@code documents} 表读取文档元信息（文件名、归属分组、状态）。
 */
@Mapper
public interface DocumentReadMapper extends BaseMapper<DocumentEntity> {
}
