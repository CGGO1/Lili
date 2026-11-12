package com.lili.rag.ingestion.service.pipeline.parser;

import com.lili.rag.ingestion.service.pipeline.parser.TextDecodingSupport;

import java.io.InputStream;
import java.util.Locale;
import java.util.Set;

/**
 * TXT 纯文本文档解析器。
 *
 * <h3>支持的格式</h3>
 * <p>支持扩展名为 {@code .txt} 的纯文本文件。</p>
 *
 * <h3>解析策略</h3>
 * <ol>
 *     <li>通过 {@link TextDecodingSupport} 自动检测文本编码（UTF-8 BOM、UTF-16 BOM、
 *         无 BOM UTF-8、GB18030）并解码为字符串</li>
 *     <li>统一换行符：将所有 {@code \r\n} 和独立的 {@code \r} 转换为 {@code \n}</li>
 *     <li>去除首尾空白字符</li>
 * </ol>
 *
 * <h3>异常处理</h3>
 * <p>如果编码检测失败或读取异常，将抛出包含 "TXT 文档解析失败" 消息的
 * {@link com.lili.rag.common.exception.BusinessException}。</p>
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
public class TxtDocumentParser implements DocumentParser {

    /**
     * 支持的全部纯文本 / 代码 / 配置文件扩展名。
     * <p>这些格式本质上都是「可读文本」，直接复用自动编码检测 + 换行规范化逻辑即可，
     * 无需专用解析器。注意 {@code md} 已由 {@link MdDocumentParser} 接管，不要在此声明。</p>
     */
    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of(
            "txt", "csv", "tsv", "json", "xml", "html", "htm", "log",
            "yaml", "yml", "toml", "properties", "conf", "config", "ini", "cfg",
            "sql", "css", "scss", "less", "markdown",
            "js", "jsx", "mjs", "cjs", "ts", "tsx", "java", "kt", "kts",
            "py", "rb", "php", "go", "rs", "c", "cpp", "cc", "h", "hpp",
            "cs", "sh", "bash", "zsh", "bat", "cmd", "ps1", "pl", "pm",
            "swift", "r", "m", "mm", "vue", "svelte", "dart", "scala", "groovy",
            "svg"
    );

    /**
     * 判断是否支持指定扩展名（大小写不敏感）。
     *
     * @param extension 文件扩展名
     * @return 当扩展名属于受支持的纯文本 / 代码 / 配置类型时返回 {@code true}
     */
    @Override
    public boolean supports(String extension) {
        return extension != null && SUPPORTED_EXTENSIONS.contains(extension.toLowerCase(Locale.ROOT));
    }

    /**
     * 解析 TXT 文件内容为纯文本。
     *
     * @param inputStream TXT 文件的输入流
     * @return 换行符统一为 {@code \n} 且去除首尾空白的纯文本
     * @throws com.lili.rag.common.exception.BusinessException 当编码检测或解码失败时抛出
     */
    @Override
    public String parse(InputStream inputStream) {
        return normalizeText(TextDecodingSupport.decode(inputStream, "TXT 文档解析失败"));
    }

    /**
     * 规范化文本：统一换行符、去除首尾空白。
     *
     * @param content 原始文本内容
     * @return 规范化后的文本
     */
    private String normalizeText(String content) {
        return content.replace("\r\n", "\n").replace('\r', '\n').trim();
    }
}
