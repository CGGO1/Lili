package com.lili.rag.ingestion.service.pipeline.transformer;

/**
 * 语义块类型。
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
enum BlockType {
    /** 标题行（用于维护章节路径，自身不入切片内容，仅驱动 outline） */
    HEADING,
    /** 普通段落 */
    PARAGRAPH,
    /** Markdown / 文本表格，原子不可分割 */
    TABLE,
    /** 代码围栏块，原子不可分割 */
    CODE,
    /** 列表（连续列表项），原子不可分割 */
    LIST
}
