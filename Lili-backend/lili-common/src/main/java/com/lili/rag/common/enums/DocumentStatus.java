package com.lili.rag.common.enums;

/** 文档处理状态 */
public enum DocumentStatus {
    /** 已上传，等待处理 */
    UPLOADED,
    /** 正在切片/向量化 */
    PROCESSING,
    /** 解析中：正在读取并解析文档、清洗文本 */
    PARSING,
    /** 切片中：正在按结构边界切分为语义块 */
    CHUNKING,
    /** 向量化中：正在写入向量库与 ES 索引 */
    VECTORIZING,
    /** 处理完成，可被检索 */
    READY,
    /** 处理失败 */
    FAILED
}
