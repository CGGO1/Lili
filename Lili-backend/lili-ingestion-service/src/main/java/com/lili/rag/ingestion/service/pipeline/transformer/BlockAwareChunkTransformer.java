package com.lili.rag.ingestion.service.pipeline.transformer;

import org.springframework.ai.document.Document;
import org.springframework.ai.document.DocumentTransformer;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 块级结构感知分块器（对标 ragent 的 block-aware chunking）。
 *
 * <p>与 {@link StructureAwareChunkTransformer} 的最大差异：</p>
 * <ul>
 *     <li><b>原子块保护</b>：表格、代码围栏、连续列表项作为不可分割单元，
 *         不再被中途切断（对服装工艺单、BOM 表、规格书等表格/代码密集文档至关重要）；</li>
 *     <li><b>章节路径注入向量文本</b>：把当前 outline 前缀拼接到切片文本，
 *         使向量检索具备层级语义上下文（ragent 的 {@code embeddingText = 章节路径 + 正文} 思路）；</li>
 *     <li><b>预算打包 + 重叠</b>：按 token 预算贪心打包，跨切片保留重叠窗口以维持上下文连续。</li>
 * </ul>
 *
 * <p>通过 {@code ingestion.chunking.strategy=block-aware} 激活；默认仍使用 {@link StructureAwareChunkTransformer}，
 * 因此<b>不改变现有行为</b>。</p>
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
@Component
public class BlockAwareChunkTransformer implements DocumentTransformer {

    /** 分块策略标识，写入分块元数据 */
    private static final String STRATEGY = "block-aware-v1";
    /** 每 token 估算字符数（与 Lili 简化口径一致：1:1） */
    private static final int CHARS_PER_TOKEN = 1;

    private final ChunkingProperties properties;

    public BlockAwareChunkTransformer(ChunkingProperties properties) {
        this.properties = properties;
    }

    @Override
    public List<Document> apply(List<Document> documents) {
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }
        List<Document> result = new ArrayList<>();
        for (Document document : documents) {
            result.addAll(chunkDocument(document));
        }
        return result;
    }

    private List<Document> chunkDocument(Document source) {
        String text = source.getText();
        if (text == null || text.isBlank()) {
            return List.of();
        }
        BlockExtractor extractor = new BlockExtractor(
                properties.isAtomicTables(),
                properties.isAtomicCode(),
                properties.isAtomicLists(),
                properties.isDetectHeadings()
        );
        List<Block> blocks = extractor.extract(text);
        if (blocks.isEmpty()) {
            return List.of();
        }

        int maxTokens = Math.max(1, properties.getMaxTokens() * CHARS_PER_TOKEN);
        int overlapChars = Math.max(0, properties.getOverlapTokens() * CHARS_PER_TOKEN);

        List<Document> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        List<Block> currentBlocks = new ArrayList<>();
        int currentStart = blocks.get(0).charStart();
        int chunkIndex = 0;
        String lastRendered = null;

        for (Block block : blocks) {
            int blockTokens = block.estimateTokens();

            // 当前已累积内容，且加入本块会超预算 → 先flush
            if (!currentBlocks.isEmpty() && current.length() + blockTokens > maxTokens) {
                lastRendered = flush(chunks, source, current, currentBlocks, currentStart, lastRendered,
                        overlapChars, chunkIndex++);
                current.setLength(0);
                currentBlocks.clear();
                currentStart = block.charStart();
            }
            if (current.length() > 0) {
                current.append("\n\n");
            }
            current.append(block.text());
            currentBlocks.add(block);
        }
        if (!currentBlocks.isEmpty()) {
            flush(chunks, source, current, currentBlocks, currentStart, lastRendered, overlapChars, chunkIndex++);
        }
        return chunks;
    }

    /**
     * 构建单个切片 Document：注入章节路径前缀 + 重叠窗口，回填元数据。
     *
     * @return 本次渲染的切片文本（供下一个切片的重叠窗口使用）
     */
    private String flush(List<Document> chunks, Document source, StringBuilder contentBuilder,
                         List<Block> blocks, int charStart, String lastRendered,
                         int overlapChars, int chunkIndex) {
        List<String> outline = blocks.get(0).outlinePath();
        String outlinePrefix = (properties.isPrependOutline() && !outline.isEmpty())
                ? String.join(" > ", outline) + "\n" : "";
        String overlapPrefix = (overlapChars > 0 && lastRendered != null && !lastRendered.isEmpty())
                ? tail(lastRendered, overlapChars) + "\n" : "";

        String rendered = outlinePrefix + overlapPrefix + contentBuilder;
        int charEnd = charStart + rendered.length();

        Map<String, Object> metadata = new LinkedHashMap<>();
        if (source.getMetadata() != null) {
            metadata.putAll(source.getMetadata());
        }
        metadata.put("sectionPath", String.join(" > ", outline));
        metadata.put("charStart", charStart);
        metadata.put("charEnd", charEnd);
        metadata.put("chunkStrategy", STRATEGY);
        metadata.put("blockTypes", blocks.stream().map(b -> b.type().name()).distinct()
                .collect(Collectors.joining(",")));

        String id = source.getId() == null ? null : source.getId() + ":" + chunkIndex;
        chunks.add(Document.builder()
                .id(id)
                .text(rendered)
                .metadata(metadata)
                .build());
        return rendered;
    }

    /** 取字符串尾部最多 {@code n} 个字符 */
    private static String tail(String str, int n) {
        if (str.length() <= n) {
            return str;
        }
        return str.substring(str.length() - n);
    }
}
