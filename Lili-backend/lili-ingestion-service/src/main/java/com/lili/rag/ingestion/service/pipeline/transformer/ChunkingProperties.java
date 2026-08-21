package com.lili.rag.ingestion.service.pipeline.transformer;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 文档分块配置属性，绑定前缀 {@code ingestion.chunking}。
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
@ConfigurationProperties(prefix = "ingestion.chunking")
@Data
public class ChunkingProperties {

    /** 目标 token 数 */
    private int targetTokens = 500;
    /** 最大 token 数 */
    private int maxTokens = 800;
    /** 重叠 token 数 */
    private int overlapTokens = 80;

    /** 分块策略：structure-aware（默认，维持现状）或 block-aware（ragent 风格块级分块） */
    private ChunkStrategy strategy = ChunkStrategy.STRUCTURE_AWARE;
    /** 是否将章节路径（outline）注入切片文本（进入向量检索上下文） */
    private boolean prependOutline = true;
    /** 表格是否作为原子块（不被切断） */
    private boolean atomicTables = true;
    /** 代码围栏是否作为原子块 */
    private boolean atomicCode = true;
    /** 连续列表项是否作为原子块 */
    private boolean atomicLists = true;
    /** 是否启发式识别标题以维护章节路径 */
    private boolean detectHeadings = true;

    /** 使用默认值构造。 */
    public ChunkingProperties() {
    }

    /**
     * @param targetTokens  目标 token 数
     * @param maxTokens     最大 token 数
     * @param overlapTokens 重叠 token 数
     */
    public ChunkingProperties(int targetTokens, int maxTokens, int overlapTokens) {
        this.targetTokens = targetTokens;
        this.maxTokens = maxTokens;
        this.overlapTokens = overlapTokens;
    }

    /** 分块策略枚举 */
    public enum ChunkStrategy {
        /** 现有结构感知分块（标题/段落/句子递归切分） */
        STRUCTURE_AWARE,
        /** ragent 风格块级结构感知分块（原子表格/代码/列表 + 章节路径注入） */
        BLOCK_AWARE
    }
}
