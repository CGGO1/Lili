package com.lili.rag.ingestion.service.pipeline.parser;

import com.lili.rag.common.exception.BusinessException;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;

import java.io.IOException;
import java.io.InputStream;

/**
 * 老版 DOC 文档解析器，基于 Apache POI HWPF（OLE2 复合文档格式）。
 *
 * <h3>设计取舍</h3>
 * <p>老版 {@code .doc} 没有开放 XML 结构，POI 对其结构化支持远弱于 docx。
 * 这里采用 {@link WordExtractor} 提取可读全文（含段落与表格文字），
 * 由各段落/换行自然分段，交由前端 Markdown 渲染器展示。
 * 内容完整、行为稳健，适合知识库"内容核对"场景。</p>
 *
 * <p>标题层级 / 列表符号等结构化信息在 .doc 中提取成本高且跨版本不稳，
 * 此处不强行还原，仅保证文本内容不丢失（与 RAG 切片同源）。</p>
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
public class DocDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String extension) {
        return "doc".equalsIgnoreCase(extension);
    }

    @Override
    public String parse(InputStream inputStream) {
        try (HWPFDocument document = new HWPFDocument(inputStream);
             WordExtractor extractor = new WordExtractor(document)) {
            String text = extractor.getText();
            if (text == null) {
                return "";
            }
            return text.replace("\r\n", "\n").replace('\r', '\n').trim();
        } catch (IOException e) {
            throw new BusinessException("DOC 文档解析失败", e);
        }
    }
}
