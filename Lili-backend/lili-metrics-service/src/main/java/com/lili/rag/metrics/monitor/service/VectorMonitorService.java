package com.lili.rag.metrics.monitor.service;

import com.lili.rag.metrics.monitor.model.vo.VectorCollectionVO;

import java.util.List;

/**
 * 向量监控：直连 Milvus 获取各 collection 的实体数、维度、索引状态。
 */
public interface VectorMonitorService {
    List<VectorCollectionVO> listCollections();
}
