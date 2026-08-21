package com.lili.rag.ingestion.service.pipeline.transformer;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 从清洗后的纯文本中抽取语义块（Block）。
 *
 * <p>设计目标（对齐 ragent 的 block-aware 理念，但适配 Lili 现有"解析器产出纯文本"的链路）：</p>
 * <ul>
 *     <li><b>原子块</b>：代码围栏、Markdown 表格、连续列表项作为不可分割单元，绝不被切断；</li>
 *     <li><b>标题驱动章节路径</b>：启发式识别标题（短行 / 编号 / 全大写等），维护 outline 栈，
 *         后续块携带当前章节路径，用于注入向量文本；</li>
 *     <li><b>段落</b>：以空行为边界聚合，作为可合并单元。</li>
 * </ul>
 *
 * <h3>已知限制</h3>
 * Lili 的 {@code MdDocumentParser} 在解析阶段会剥离 {@code #}、代码围栏等结构标记（PDF/DOCX 保留代码围栏），
 * 因此 MD 的标题层级依赖<b>启发式</b>识别，可能漏判/误判；PDF/DOCX 的表格/代码识别更可靠。
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
class BlockExtractor {

    /** 章节路径最大深度，防止 outline 无限增长 */
    private static final int MAX_OUTLINE_DEPTH = 6;
    /** 标题最大字符数（超过视为非标题） */
    private static final int MAX_HEADING_LENGTH = 50;
    /** 列表项前缀正则 */
    private static final Pattern LIST_ITEM = Pattern.compile("^(\\s*[-*+]\\s+|\\s*\\d+[.、]\\s+)");
    /** 表格行（至少含一个 '|'） */
    private static final Pattern TABLE_ROW = Pattern.compile("\\|");
    /** 表格分隔行（如 {@code |---|:--|}） */
    private static final Pattern TABLE_SEPARATOR = Pattern.compile("^\\s*\\|?\\s*:?-{2,}\\s*(\\|\\s*:?-{2,}\\s*)+\\|?\\s*$");

    private final boolean atomicTables;
    private final boolean atomicCode;
    private final boolean atomicLists;
    private final boolean detectHeadings;

    BlockExtractor(boolean atomicTables, boolean atomicCode, boolean atomicLists, boolean detectHeadings) {
        this.atomicTables = atomicTables;
        this.atomicCode = atomicCode;
        this.atomicLists = atomicLists;
        this.detectHeadings = detectHeadings;
    }

    /**
     * 将整篇文档文本切分为语义块列表（按出现顺序）。
     *
     * @param text 清洗后的纯文本（\n 分隔）
     * @return 语义块列表，每个块携带其起始时的章节路径快照
     */
    List<Block> extract(String text) {
        List<Block> blocks = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return blocks;
        }
        List<Integer> lineStarts = computeLineStarts(text);
        int n = lineStarts.size();
        List<String> outline = new ArrayList<>();

        int i = 0;
        while (i < n) {
            int lineStart = lineStarts.get(i);
            int lineEnd = (i + 1 < n) ? lineStarts.get(i + 1) - 1 : text.length();
            String line = text.substring(lineStart, lineEnd);

            // 1) 代码围栏：原子块
            Fence fence = atomicCode ? openFence(line) : null;
            if (fence != null) {
                int j = i + 1;
                StringBuilder sb = new StringBuilder(line);
                while (j < n) {
                    int js = lineStarts.get(j);
                    int je = (j + 1 < n) ? lineStarts.get(j + 1) - 1 : text.length();
                    String lj = text.substring(js, je);
                    sb.append("\n").append(lj);
                    if (isClosingFence(lj, fence)) {
                        j++;
                        break;
                    }
                    j++;
                }
                int blockEnd = j < n ? lineStarts.get(j) : text.length();
                blocks.add(new Block(BlockType.CODE, sb.toString(), lineStart, blockEnd, snapshot(outline)));
                i = j;
                continue;
            }

            // 2) Markdown 表格：表头行 + 分隔行，原子块
            if (atomicTables && looksLikeTableRow(line)
                    && i + 1 < n && isTableSeparator(lineAt(text, lineStarts, i + 1))) {
                int j = i;
                StringBuilder sb = new StringBuilder();
                while (j < n && looksLikeTableRow(lineAt(text, lineStarts, j))) {
                    if (sb.length() > 0) {
                        sb.append("\n");
                    }
                    sb.append(lineAt(text, lineStarts, j));
                    j++;
                }
                int blockStart = lineStarts.get(i);
                int blockEnd = j < n ? lineStarts.get(j) : text.length();
                blocks.add(new Block(BlockType.TABLE, sb.toString(), blockStart, blockEnd, snapshot(outline)));
                i = j;
                continue;
            }

            // 3) 列表：连续列表项，原子块
            if (atomicLists && isListItem(line)) {
                int j = i;
                StringBuilder sb = new StringBuilder();
                while (j < n && isListItem(lineAt(text, lineStarts, j))) {
                    if (sb.length() > 0) {
                        sb.append("\n");
                    }
                    sb.append(lineAt(text, lineStarts, j));
                    j++;
                }
                int blockStart = lineStarts.get(i);
                int blockEnd = j < n ? lineStarts.get(j) : text.length();
                blocks.add(new Block(BlockType.LIST, sb.toString(), blockStart, blockEnd, snapshot(outline)));
                i = j;
                continue;
            }

            // 4) 标题：更新 outline，并作为普通内容块保留（与后续内容同段）
            if (detectHeadings && isHeadingLike(line)) {
                pushOutline(outline, line.strip());
                blocks.add(new Block(BlockType.PARAGRAPH, line.strip(), lineStart, lineEnd, snapshot(outline)));
                i++;
                continue;
            }

            // 5) 空行：段间分隔，跳过
            if (line.isBlank()) {
                i++;
                continue;
            }

            // 6) 段落：聚合连续"普通"行（非空白、非表格/列表/代码/标题）
            int j = i;
            StringBuilder sb = new StringBuilder();
            while (j < n) {
                String lj = lineAt(text, lineStarts, j);
                if (lj.isBlank()) {
                    break;
                }
                if (atomicCode && openFence(lj) != null) {
                    break;
                }
                if (atomicTables && looksLikeTableRow(lj) && j + 1 < n
                        && isTableSeparator(lineAt(text, lineStarts, j + 1))) {
                    break;
                }
                if (atomicLists && isListItem(lj)) {
                    break;
                }
                if (detectHeadings && isHeadingLike(lj)) {
                    break;
                }
                if (sb.length() > 0) {
                    sb.append("\n");
                }
                sb.append(lj);
                j++;
            }
            int blockStart = lineStarts.get(i);
            int blockEnd = j < n ? lineStarts.get(j) : text.length();
            blocks.add(new Block(BlockType.PARAGRAPH, sb.toString(), blockStart, blockEnd, snapshot(outline)));
            i = j;
        }
        return blocks;
    }

    // ===== 内部工具 =====

    private static List<Integer> computeLineStarts(String text) {
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        for (int k = 0; k < text.length(); k++) {
            if (text.charAt(k) == '\n') {
                starts.add(k + 1);
            }
        }
        return starts;
    }

    private static String lineAt(String text, List<Integer> starts, int idx) {
        int s = starts.get(idx);
        int e = (idx + 1 < starts.size()) ? starts.get(idx + 1) - 1 : text.length();
        return text.substring(s, e);
    }

    private static List<String> snapshot(List<String> outline) {
        return new ArrayList<>(outline);
    }

    private static void pushOutline(List<String> outline, String heading) {
        if (outline.size() >= MAX_OUTLINE_DEPTH) {
            outline.remove(0);
        }
        outline.add(heading);
    }

    private static boolean looksLikeTableRow(String line) {
        return TABLE_ROW.matcher(line).find();
    }

    private static boolean isTableSeparator(String line) {
        return TABLE_SEPARATOR.matcher(line).find();
    }

    private static boolean isListItem(String line) {
        return LIST_ITEM.matcher(line).find();
    }

    /**
     * 启发式标题识别：非空、长度适中、不以句末标点结尾，且满足下列之一：
     * 编号开头、全大写（含空格）、前后有空行。
     */
    private static boolean isHeadingLike(String line) {
        String t = line.strip();
        if (t.isEmpty() || t.length() > MAX_HEADING_LENGTH) {
            return false;
        }
        if (t.matches(".*[。.!?；;：:]$")) {
            return false;
        }
        if (t.matches("^\\d+[.、]\\s*\\S.*")) {
            return true;
        }
        if (t.matches("^[A-Z0-9][A-Z0-9 \\-/_]{1," + (MAX_HEADING_LENGTH - 2) + "}$")
                && !t.matches(".*[a-z].*")) {
            return true;
        }
        return false;
    }

    private static Fence openFence(String line) {
        int indent = 0;
        while (indent < line.length() && line.charAt(indent) == ' ') {
            indent++;
        }
        if (indent > 3 || indent == line.length()) {
            return null;
        }
        char marker = line.charAt(indent);
        if (marker != '`' && marker != '~') {
            return null;
        }
        int length = 0;
        int k = indent;
        while (k < line.length() && line.charAt(k) == marker) {
            length++;
            k++;
        }
        return length >= 3 ? new Fence(marker, length) : null;
    }

    private static boolean isClosingFence(String line, Fence fence) {
        int indent = 0;
        while (indent < line.length() && line.charAt(indent) == ' ') {
            indent++;
        }
        if (indent > 3 || indent == line.length() || line.charAt(indent) != fence.marker()) {
            return false;
        }
        int length = 0;
        int k = indent;
        while (k < line.length() && line.charAt(k) == fence.marker()) {
            length++;
            k++;
        }
        return length >= fence.length() && line.substring(indent + length).isBlank();
    }

    /** 代码围栏分隔符 */
    private record Fence(char marker, int length) {}
}
