package com.lili.rag.ingestion.service.pipeline.transformer;

/**
 * 从清洗后纯文本中抽取出的语义块。
 *
 * <p>块是分块的最小语义单元：表格、代码、列表作为<b>不可分割的原子块</b>，
 * 段落、标题作为可合并单元。块在文档中的字符区间用于回填元数据与溯源。</p>
 *
 * @param type        块类型
 * @param text        块正文（不含已剥离的结构标记）
 * @param charStart   块在原始文档文本中的起始字符下标（含）
 * @param charEnd     块在原始文档文本中的结束字符下标（不含）
 * @param outlinePath 截至该块时累积的章节路径（标题块会更新此路径）
 * @author Lili-RAG Team
 * @since 1.0.0
 */
record Block(
        BlockType type,
        String text,
        int charStart,
        int charEnd,
        java.util.List<String> outlinePath
) {

    /** 估算 token 数（与 Lili 现有简化口径保持一致：1 字符 ≈ 1 token） */
    int estimateTokens() {
        return Math.max(1, text.length());
    }
}
