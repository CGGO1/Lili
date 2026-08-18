package com.lili.rag.ingestion.service.pipeline.parser;

import com.lili.rag.common.exception.BusinessException;
import org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.xwpf.usermodel.BodyElementType;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHyperlinkRun;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFPicture;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipException;

/**
 * DOCX 文档解析器，基于 Apache POI。
 *
 * <h3>支持的格式</h3>
 * <p>支持扩展名为 {@code .docx} 的 Word 文档（Office Open XML 格式）。
 * 注意：不支持旧版 {@code .doc} 格式（OLE2 复合文档格式）。</p>
 *
 * <h3>解析策略（结构化 Markdown 风格输出）</h3>
 * <ol>
 *   <li>按文档元素顺序遍历：段落 → 表格交替处理，而不是用 XWPFWordExtractor 拍平成字符串</li>
 *   <li>标题：按样式名（Heading 1..9 / 标题 1..9 / 标题 一..九）映射 # ~ ######### 前缀，保留层级</li>
 *   <li>段落：每个非空段落后跟空行，避免所有文字堆在一起</li>
 *   <li>列表：
 *     <ul>
 *       <li>无序列表：`- ` 前缀；嵌套按缩进数加两个空格前缀</li>
 *       <li>有序列表：`1. ` / `2. ` 前缀，按 lvl 分组计数；嵌套按缩进数加前缀</li>
 *     </ul>
 *   </li>
 *   <li>表格：转换为 Markdown 表格（含表头分隔行），单元格换行替换为 `&lt;br&gt;`，保留多行内容</li>
 *   <li>超链接：转换为 `[显示文本](URL)`，URL 为空时只保留文本</li>
 *   <li>图片：转换为 `![图片-N](位置占位)` 占位符，保留图片在文档中的上下文位置</li>
 *   <li>末尾统一规范化换行符（\r\n / \r → \n），trim 首尾空白</li>
 * </ol>
 *
 * <h3>为什么不用 XWPFWordExtractor.getText()？</h3>
 * <p>WordExtractor 只会把所有内容（段落/表格/列表）直接用 "\n" 拼接：
 * 标题层级、列表序号/圆点、表格行列、段落分隔全部丢失。
 * 对于知识库 RAG 切片来说语义边界完全无法识别，最终导致切片"一坨堆在一起"、
 * 问答检索命中的上下文毫无结构。解析为 Markdown 风格文本后，
 * ChunkService 可以按标题/段落/表格边界精确切片，同时预览文本也更接近原 Word 排版。</p>
 *
 * <h3>异常处理</h3>
 * <ul>
 *   <li>{@link NotOfficeXmlFileException} 或 {@link ZipException} —— 提示文件不是合法 Word 文档</li>
 *   <li>{@link IOException} 及其他 I/O 异常 —— 提示解析失败</li>
 * </ul>
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
public class DocxDocumentParser implements DocumentParser {

    // ───────────────────────────────── 常量 ─────────────────────────────────

    /** 标题 9 级最大哈希前缀字符数 */
    private static final int MAX_HEADING_LEVEL = 9;

    /** 每一层列表/缩进对应的前缀空格数 */
    private static final int INDENT_SPACES_PER_LEVEL = 2;

    // ─────────────────────────────── 公共方法 ───────────────────────────────

    @Override
    public boolean supports(String extension) {
        return "docx".equalsIgnoreCase(extension);
    }

    @Override
    public String parse(InputStream inputStream) {
        try (XWPFDocument document = new XWPFDocument(inputStream)) {
            // 收集文档样式（用于识别标题、列表类型等）
            Set<String> headingStyleIds = collectHeadingStyleIds(document);
            StringBuilder sb = new StringBuilder(4096);
            // 有序列表按 level 分组自增计数，跨段落保持序号
            int[] orderedCounters = new int[MAX_HEADING_LEVEL + 2];
            // 记录上一次写入的最后一行是否已经是换行，避免重复空行
            LineTailState state = new LineTailState();
            for (IBodyElement element : document.getBodyElements()) {
                BodyElementType type = element.getElementType();
                if (type == BodyElementType.PARAGRAPH) {
                    XWPFParagraph p = element instanceof XWPFParagraph xp ? xp : null;
                    if (p == null) continue;
                    appendParagraph(sb, p, headingStyleIds, orderedCounters, state);
                } else if (type == BodyElementType.TABLE) {
                    XWPFTable table = element instanceof XWPFTable t ? t : null;
                    if (table == null) continue;
                    appendTable(sb, table, state);
                }
                // 其他 BodyElementType（SDT / CONTENTCONTROL 等）忽略即可
            }
            String raw = sb.toString();
            return raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        } catch (NotOfficeXmlFileException | ZipException exception) {
            throw new BusinessException("无效 DOCX 文件：文件内容不是合法的 Word 文档", exception);
        } catch (IOException exception) {
            throw new BusinessException("DOCX 文档解析失败", exception);
        }
    }

    // ───────────────────────────── 样式识别辅助 ─────────────────────────────

    /**
     * 扫描文档中所有样式，返回被识别为"标题样式"的 styleId 集合。
     * 覆盖常见中英文标题命名：
     * - Heading 1..9 / heading 1..9 / Heading1..Heading9
     * - 标题 1..9 / 标题1..标题9
     * - 标题 一/二/三/四/五/六/七/八/九
     */
    private static Set<String> collectHeadingStyleIds(XWPFDocument document) {
        Set<String> result = new HashSet<>();
        XWPFStyles styles = document.getStyles();
        if (styles == null) return result;
        // POI 5.2.5 的 XWPFStyles：
        // - 没有 numberOfStyles() / getStyleId(int)，但提供了 getProblemsLogger，
        //   也能迭代出全部 XWPFStyle。
        // - 能稳定跨版本使用的方式是：走 `listStyle()` + CTStyles 的 child 节点，
        //   或者直接迭代 document.getStyles() 上 `getStyle(String)` + 已注册 styleName。
        // 为了避免对 CTXMLBeans 结构的依赖造成更复杂的兼容问题，
        // 这里用"遍历已知 styleId 前缀 + 兜底通过 getStyleIds 容器反射"两种策略。
        List<XWPFStyle> allStyles;
        try {
            // POI 不同补丁版本：部分提供 getUsedStyles() 或 stylesProbe 迭代
            java.lang.reflect.Method m = null;
            for (String name : List.of("getUsedStyles", "listStyles")) {
                try {
                    m = XWPFStyles.class.getMethod(name);
                    if (Iterable.class.isAssignableFrom(m.getReturnType())) break;
                } catch (NoSuchMethodException ignored) {
                    // 继续试下一个名字
                }
            }
            if (m != null) {
                @SuppressWarnings("unchecked")
                Iterable<XWPFStyle> iter = (Iterable<XWPFStyle>) m.invoke(styles);
                allStyles = new ArrayList<>();
                for (XWPFStyle s : iter) if (s != null) allStyles.add(s);
            } else {
                allStyles = List.of();
            }
        } catch (Exception ignored) {
            allStyles = List.of();
        }
        // 还有 styleId 枚举：有些版本 XWPFStyles 里有一个 styleId → style 的 map
        if (allStyles.isEmpty()) {
            try {
                var f = XWPFStyles.class.getDeclaredField("styles");
                f.setAccessible(true);
                Object raw = f.get(styles);
                if (raw instanceof java.util.Map<?, ?> map) {
                    allStyles = new ArrayList<>();
                    for (Object v : map.values()) if (v instanceof XWPFStyle s) allStyles.add(s);
                } else if (raw instanceof Iterable<?> iterable) {
                    allStyles = new ArrayList<>();
                    for (Object o : iterable) if (o instanceof XWPFStyle s) allStyles.add(s);
                }
            } catch (Exception ignored) {
                // 拿不到 map，退化为空
                if (allStyles == null || allStyles.isEmpty()) allStyles = List.of();
            }
        }
        for (XWPFStyle style : allStyles) {
            String styleId = style.getStyleId();
            String name;
            try {
                name = style.getName();
            } catch (Exception ignored) {
                name = "";
            }
            if (styleId == null) continue;
            if (looksLikeHeading(styleId) || (name != null && looksLikeHeading(name))) {
                result.add(styleId);
            }
        }
        return result;
    }

    private static boolean looksLikeHeading(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        String s = raw.trim();
        // Heading1 / Heading 1 / heading-1 / heading_1
        if (s.toLowerCase().startsWith("heading")) {
            return true;
        }
        // 标题1 / 标题 1 / 标题一二三四五六七八九
        if (s.startsWith("标题")) {
            return true;
        }
        // w:outlineLvl 映射的内部样式也可能命名成 "Header ..."（极罕见），单独处理
        return s.toLowerCase().startsWith("header") && Character.isDigit(s.charAt(s.length() - 1));
    }

    /**
     * 根据 styleId / styleName 推断标题层级（1~9）；非标题返回 0。
     */
    private static int detectHeadingLevel(XWPFParagraph p, Set<String> headingStyleIds) {
        String styleId = p.getStyleID();
        // 先命中已知标题集合，再从名称中抽数字
        if (styleId != null && headingStyleIds.contains(styleId)) {
            return headingLevelFromName(styleId);
        }
        // 有些文档 styleName 写在段落属性里，styleId 没命中但 name 写了
        if (styleId != null) {
            int fromId = headingLevelFromName(styleId);
            if (fromId > 0) return fromId;
        }
        // 某些文档会用段落的 outlineLvl 属性直接标识层级
        try {
            BigInteger outlineLvl = p.getCTP() == null ? null
                    : p.getCTP().getPPr() == null ? null
                    : p.getCTP().getPPr().getOutlineLvl() == null ? null
                    : p.getCTP().getPPr().getOutlineLvl().getVal();
            if (outlineLvl != null) {
                int v = outlineLvl.intValue() + 1;
                if (v >= 1 && v <= MAX_HEADING_LEVEL) return v;
            }
        } catch (Exception ignored) {
            // POI 某些版本没有 getOutlineLvl().getVal() 方法签名，吞掉即可
        }
        return 0;
    }

    private static int headingLevelFromName(String name) {
        if (name == null) return 0;
        String lower = name.toLowerCase().replaceAll("[ _\\-]+", "");
        // heading1..heading9
        for (int level = MAX_HEADING_LEVEL; level >= 1; level--) {
            if (lower.endsWith("heading" + level) || lower.startsWith("heading" + level)
                    || lower.endsWith("h" + level) || lower.startsWith("h" + level)) {
                return level;
            }
        }
        // 中文：标题1..标题9 或 标题 一..九
        String cn = name.replace(" ", "");
        if (cn.startsWith("标题")) {
            String tail = cn.substring("标题".length());
            int digit = switch (tail) {
                case "一" -> 1;
                case "二", "貳" -> 2;
                case "三", "參" -> 3;
                case "四", "肆" -> 4;
                case "五", "伍" -> 5;
                case "六", "陸" -> 6;
                case "七", "柒" -> 7;
                case "八", "捌" -> 8;
                case "九", "玖" -> 9;
                default -> -1;
            };
            if (digit > 0) return digit;
            for (int level = MAX_HEADING_LEVEL; level >= 1; level--) {
                if (tail.equals(String.valueOf(level))) return level;
            }
        }
        return 0;
    }

    // ─────────────────────────────── 段落渲染 ───────────────────────────────

    private void appendParagraph(StringBuilder sb,
                                 XWPFParagraph p,
                                 Set<String> headingStyleIds,
                                 int[] orderedCounters,
                                 LineTailState state) {
        // 先提取段落纯内容（无任何 Markdown 装饰），用于空段落判断
        String plain = extractParagraphPlainText(p);
        if (plain.isEmpty()) {
            // Word 中的"空段落"，在 Markdown 中就是一个空行分隔，
            // 但是避免和上一段结尾重复输出。
            ensureBlankLineSeparator(sb, state);
            return;
        }

        int headingLevel = detectHeadingLevel(p, headingStyleIds);
        NumberingInfo num = detectNumberingInfo(p);

        // 列表项/标题前保留空行分隔，避免与上一段文字连在一起
        if (headingLevel > 0 || num != null) {
            ensureBlankLineSeparator(sb, state);
        }

        // 嵌套缩进前缀（用于列表层级）
        StringBuilder indentPrefix = new StringBuilder();
        int listLevel = 0;
        if (num != null) {
            listLevel = Math.min(MAX_HEADING_LEVEL, Math.max(0, num.level()));
            indentPrefix.append(" ".repeat(listLevel * INDENT_SPACES_PER_LEVEL));
        }

        // 写入列表/标题前缀
        if (headingLevel > 0) {
            String hashes = "#".repeat(Math.min(MAX_HEADING_LEVEL, headingLevel));
            sb.append(hashes).append(' ');
        } else if (num != null) {
            // Java record 对 boolean 组件的访问器名字是 `ordered()`，不是 `isOrdered()`
            if (num.ordered()) {
                // 重置低层级计数：当上层发生变化时通常 Word 已自动重置，这里按 level 升序维护
                // 每次遇到同一 level 的有序列表就自增；如果上一段不是列表，则所有 level>=listLevel 归零。
                if (!state.lastWasListOfSameLevel(listLevel)) {
                    for (int i = listLevel; i < orderedCounters.length; i++) orderedCounters[i] = 0;
                }
                orderedCounters[listLevel] += 1;
                sb.append(indentPrefix).append(orderedCounters[listLevel]).append(". ");
            } else {
                sb.append(indentPrefix).append("- ");
            }
        } else {
            // 普通段落：列表与列表之间、标题之后需要空行，段落之间也保留空行
            if (sb.length() > 0 && !state.trailingNewline) {
                sb.append('\n');
            }
        }

        // 段落正文：保留超链接、图片占位符、加粗/斜体的字符级内容
        sb.append(renderInlineContent(p));

        // 段落结尾换行：标题/段落/列表后各一个换行
        sb.append('\n');
        state.trailingNewline = true;
        state.lastHeadingLevel = headingLevel;
        state.lastListLevel = num == null ? -1 : listLevel;
        state.lastListOrdered = num != null && num.ordered();
    }

    /**
     * 抽取段落的"纯文本内容"（不含超链接 / 图片标记的装饰文字），
     * 用于判断段落是否为空。
     */
    private static String extractParagraphPlainText(XWPFParagraph p) {
        StringBuilder sb = new StringBuilder();
        for (XWPFRun run : p.getRuns()) {
            String text = run.text();
            if (text != null) sb.append(text);
        }
        return sb.toString().trim();
    }

    /**
     * 渲染段落内联内容：run 文本 / 超链接 / 图片占位符。
     * 对 run 里的换行（软回车、制表符）做等价替换，避免破坏 Markdown 结构。
     */
    private static String renderInlineContent(XWPFParagraph p) {
        StringBuilder sb = new StringBuilder();
        int imageSeq = 0;
        for (int i = 0; i < p.getRuns().size(); i++) {
            XWPFRun run = p.getRuns().get(i);
            // 优先识别超链接 run（XWPFHyperlinkRun 是 XWPFRun 子类）
            if (run instanceof XWPFHyperlinkRun link) {
                String display = link.text() == null ? "" : link.text();
                if (!display.isEmpty()) {
                    // 不同 POI 版本拿超链接 URL 的 API 差异较大：
                    //   POI 5.2.x 常用 link.getHyperlinkId() + doc.getRelationById() 获取外部 URL，
                    //   有些补丁版本又有 getURL() 方法。
                    // 这里用反射 + 多种 fallback 串联，拿不到 URL 就直接输出显示文本，
                    // 不会因为反射失败导致整段解析报错。
                    String url = resolveHyperlinkUrl(link, p.getDocument());
                    if (!url.isEmpty()) {
                        sb.append('[').append(escapeInlineBrackets(display)).append("](").append(url).append(')');
                    } else {
                        sb.append(display);
                    }
                }
                continue;
            }
            String text = run.text();
            if (text != null && !text.isEmpty()) {
                // POI 用 \r 表示软回车（word 里的 Shift+Enter），统一替换为空格，
                // 否则会把一个段落内部错误地截断成多行，影响 Markdown 列表/标题的识别。
                sb.append(text.replace('\r', ' ').replace('\t', ' '));
            }
            // 处理 run 中的内嵌图片
            List<XWPFPicture> pictures;
            try {
                pictures = run.getEmbeddedPictures();
            } catch (Exception ignored) {
                pictures = List.of();
            }
            if (pictures != null && !pictures.isEmpty()) {
                for (int j = 0; j < pictures.size(); j++) {
                    imageSeq += 1;
                    String alt = "图片-" + imageSeq;
                    sb.append("![").append(alt).append("](位置占位)");
                }
            }
        }
        return sb.toString().trim();
    }

    /**
     * 跨 POI 版本兼容地解析 XWPFHyperlinkRun 指向的 URL，拿不到就返回空串。
     */
    private static String resolveHyperlinkUrl(XWPFHyperlinkRun link, XWPFDocument doc) {
        // 方案一：高版本 POI 有 getURL() 方法
        try {
            var m = XWPFHyperlinkRun.class.getMethod("getURL");
            Object out = m.invoke(link);
            if (out instanceof String s && !s.isEmpty()) return s;
        } catch (Exception ignored) {
            // 该版本 POI 没有 getURL()，继续下一种方案
        }
        // 方案二：通过 hyperlink ID → OPCPackage 的 relationship 找 targetURI。
        //   该方案对 POI 5.2.5 稳定可用，避免依赖 getPackageRelationship() 这类小版本不稳定的 getter。
        try {
            String id = link.getHyperlinkId();
            if (id == null || id.isEmpty()) return "";
            var pkg = doc.getPackage();
            if (pkg == null) return "";
            // OPCPackage.getPart 只接受 PackagePartName，用 PackagingURIHelper 创建
            var partName = PackagingURIHelper.createPartName("/word/document.xml");
            var docPart = pkg.getPart(partName);
            if (docPart == null) return "";
            var rels = docPart.getRelationships();
            if (rels == null) return "";
            // 优先尝试 getRelationshipByID，没有就迭代
            Object rel = null;
            try {
                var m = rels.getClass().getMethod("getRelationshipByID", String.class);
                rel = m.invoke(rels, id);
            } catch (Exception ignored) {
                // fallback：迭代所有 relationship 匹配 id
            }
            if (rel == null) {
                for (var r : rels) {
                    if (r == null) continue;
                    try {
                        var ridM = r.getClass().getMethod("getId");
                        Object rid = ridM.invoke(r);
                        if (id.equals(rid)) {
                            rel = r;
                            break;
                        }
                    } catch (Exception ignored) {
                        // 某个 r 没有 getId()，跳过
                    }
                }
            }
            if (rel != null) {
                try {
                    var targetUriM = rel.getClass().getMethod("getTargetURI");
                    Object uri = targetUriM.invoke(rel);
                    if (uri != null) {
                        String s = uri.toString();
                        if (s != null && !s.isEmpty()) return s;
                    }
                } catch (Exception ignored) {
                    // 拿不到 targetURI，放弃
                }
            }
        } catch (Exception ignored) {
            // 任何兼容异常都不抛，拿不到 URL 就按普通文本渲染
        }
        return "";
    }

    /** 转义超链接显示文本中的 ]，避免破坏 Markdown 格式 */
    private static String escapeInlineBrackets(String display) {
        return display.replace("\\", "\\\\").replace("]", "\\]");
    }

    /**
     * 识别段落是否为 Word 自动编号/项目符号列表，返回 level 和 ordered 信息。
     * 识别顺序：
     * 1. POI 的 numID / ilvl 属性（原生 Word 列表）
     * 2. 兜底：段落第一个非空 run 开头就是手动打的 `1. ` / `- ` / `* ` 等
     */
    private static NumberingInfo detectNumberingInfo(XWPFParagraph p) {
        // 方式一：从 CTP 的 numPr 属性取 numID 与 ilvl
        try {
            if (p.getCTP() != null
                    && p.getCTP().getPPr() != null
                    && p.getCTP().getPPr().getNumPr() != null) {
                var numPr = p.getCTP().getPPr().getNumPr();
                BigInteger ilvl = numPr.getIlvl() == null ? null : numPr.getIlvl().getVal();
                int level = ilvl == null ? 0 : Math.max(0, ilvl.intValue());
                // ordered 判断：如果 numID 存在且 Word 内部是"multilevel"/"singleLevel" 里的有序类型，
                // POI 没有提供直接 API 判断有序/无序，这里结合缩进 + 文本启发式兜底。
                // 大部分中文模板下：ordered 会给出数字编号文本（1. / 2.）；
                // 无序给出 `• / ○ / ▪` 等项目符号。
                boolean ordered = guessOrdered(p);
                return new NumberingInfo(level, ordered);
            }
        } catch (Exception ignored) {
            // POI 某些模板没生成 numPr 节点，走兜底逻辑
        }
        // 方式二：手动输入的列表符号启发式
        String firstChars = firstCharactersOfParagraph(p, 6);
        if (firstChars != null) {
            if (firstChars.startsWith("- ") || firstChars.startsWith("* ") || firstChars.startsWith("+ ")
                    || firstChars.startsWith("•") || firstChars.startsWith("○") || firstChars.startsWith("▪")
                    || firstChars.startsWith("●") || firstChars.startsWith("◆") || firstChars.startsWith("■")) {
                return new NumberingInfo(0, false);
            }
            // 1. / 2) / (1) / 1、 这类中文/英文编号
            if (firstChars.length() >= 2 && Character.isDigit(firstChars.charAt(0))) {
                int i = 1;
                while (i < firstChars.length() && Character.isDigit(firstChars.charAt(i))) i++;
                if (i < firstChars.length()) {
                    char sep = firstChars.charAt(i);
                    if (sep == '.' || sep == ')' || sep == '、' || sep == '．') {
                        return new NumberingInfo(0, true);
                    }
                }
            }
        }
        return null;
    }

    private static boolean guessOrdered(XWPFParagraph p) {
        // 文档里带编号的段落，在 POI 渲染时会在段落前自带"1. / (1) / 一、"文本，
        // 直接读段落开头，如果是数字编号就是有序，否则默认无序。
        String head = firstCharactersOfParagraph(p, 4);
        if (head == null || head.isEmpty()) return false;
        // 去掉项目符号类字符
        char first = head.charAt(0);
        if (Character.isDigit(first)) return true;
        // 中文大写数字开头也算有序（一、二、三）
        Set<String> cnOrdinals = Set.of("一", "二", "三", "四", "五", "六", "七", "八", "九", "十");
        for (String c : cnOrdinals) {
            if (head.startsWith(c)) return true;
        }
        return false;
    }

    private static String firstCharactersOfParagraph(XWPFParagraph p, int count) {
        StringBuilder sb = new StringBuilder();
        for (XWPFRun run : p.getRuns()) {
            String text = run.text();
            if (text == null) continue;
            for (int i = 0; i < text.length() && sb.length() < count; i++) {
                sb.append(text.charAt(i));
            }
            if (sb.length() >= count) break;
        }
        return sb.toString();
    }

    // ─────────────────────────────── 表格渲染 ───────────────────────────────

    private static void appendTable(StringBuilder sb, XWPFTable table, LineTailState state) {
        List<List<String>> rows = new ArrayList<>();
        int maxCols = 0;
        for (XWPFTableRow row : table.getRows()) {
            List<String> cells = new ArrayList<>();
            for (XWPFTableCell cell : row.getTableCells()) {
                // 单元格内可能有多段，用 <br> 连接以便在 Markdown 中仍显示换行关系
                String cellText = renderCellText(cell);
                cells.add(escapeTableCell(cellText));
            }
            if (!cells.isEmpty()) {
                maxCols = Math.max(maxCols, cells.size());
                rows.add(cells);
            }
        }
        if (rows.isEmpty()) return;
        // 表格与上一段内容之间空一行，避免 Markdown 解析器和正文粘连
        ensureBlankLineSeparator(sb, state);
        // 填充缺列，保证每行维度一致
        for (List<String> row : rows) {
            while (row.size() < maxCols) row.add("");
        }
        List<String> header = rows.get(0);
        // 第一行：表头
        sb.append('|');
        for (String h : header) sb.append(' ').append(h).append(" |");
        sb.append('\n');
        // 第二行：--- 分隔线
        sb.append('|');
        for (int i = 0; i < maxCols; i++) sb.append(" --- |");
        sb.append('\n');
        // 第三行起：表体
        for (int i = 1; i < rows.size(); i++) {
            sb.append('|');
            for (String c : rows.get(i)) sb.append(' ').append(c).append(" |");
            sb.append('\n');
        }
        // 表格结束保留一个额外换行
        sb.append('\n');
        state.trailingNewline = true;
        state.lastHeadingLevel = 0;
        state.lastListLevel = -1;
    }

    /**
     * 单元格文本渲染：段落间用 `<br>` 连接（Markdown 表格中不能直接换行），
     * 同时保留单元格内部的列表/标题/超链接占位。
     */
    private static String renderCellText(XWPFTableCell cell) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cell.getParagraphs().size(); i++) {
            if (i > 0) sb.append("<br>");
            XWPFParagraph p = cell.getParagraphs().get(i);
            String rendered = renderInlineContent(p);
            if (!rendered.isEmpty()) sb.append(rendered);
        }
        return sb.toString().trim();
    }

    /**
     * Markdown 表格中的 | 与换行必须做转义，否则会破坏列边界。
     */
    private static String escapeTableCell(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        return raw
                .replace("\r\n", "<br>")
                .replace("\r", "<br>")
                .replace("\n", "<br>")
                .replace("|", "\\|");
    }

    // ───────────────────────────── 换行分隔辅助 ─────────────────────────────

    /**
     * 确保当前缓冲区结尾存在"空行分隔"（即结尾有两个连续 \n）。
     * 用于：标题前、列表前、表格前、空段落映射为空分隔等场景，
     * 避免 Markdown 内容和上一段粘连（例如正文后直接跟 # 标题必须有 \n\n 才能识别为标题）。
     */
    private static void ensureBlankLineSeparator(StringBuilder sb, LineTailState state) {
        int n = sb.length();
        if (n == 0) return;
        if (state.blankLineAhead) {
            state.trailingNewline = true;
            return;
        }
        if (!state.trailingNewline) {
            sb.append('\n');
        }
        // 再追加一个空行，保证形成 \n\n
        sb.append('\n');
        state.trailingNewline = true;
        state.blankLineAhead = true;
    }

    // ───────────────────────────── 内部记录类 ──────────────────────────────

    /**
     * 段落列表类型识别结果。
     * level: 0 表示顶层，每深入一层 +1（对应 Word 里的 indent/ilvl）。
     * ordered: true=1. 2. 3.，false=- * 项目符号。
     */
    private record NumberingInfo(int level, boolean ordered) {}

    /**
     * 上一行/上一段的状态，用于避免重复写入空行，以及有序列表的按层级计数。
     */
    private static final class LineTailState {
        /** 缓冲区末尾是否是 '\n' */
        boolean trailingNewline = false;
        /** ensureBlankLineSeparator 已经打过一个空行分隔，后面若没有实际内容不再重复打 */
        boolean blankLineAhead = false;
        /** 上一段如果是标题，记录其层级（预留扩展） */
        int lastHeadingLevel = 0;
        /** 上一段如果是列表，记录其层级，非列表为 -1 */
        int lastListLevel = -1;
        /** 上一段是有序列表则为 true */
        boolean lastListOrdered = false;

        /** 上一段和当前段是否都是"同一层级的有序列表"，用于决定是否重置计数器 */
        boolean lastWasListOfSameLevel(int currentLevel) {
            return lastListLevel == currentLevel && lastListOrdered;
        }
    }
}
