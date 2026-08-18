package com.lili.rag.ingestion.service.pipeline.parser;

import com.lili.rag.common.exception.BusinessException;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xslf.usermodel.XMLSlideShow;

import java.io.IOException;
import java.io.InputStream;

/**
 * PPTX 演示文稿解析器，基于 Apache POI XSLF，支持 {@code .pptx}（OOXML）格式。
 *
 * <h3>解析策略</h3>
 * <p>每张幻灯片作为独立小节（{@code ## 幻灯片 N}），提取其中所有文本形状（标题、正文、文本框）
 * 的文本内容，按在幻灯片中的出现顺序依次输出。图片、图表等非文本元素会被忽略（仅保留文字语义，
 * 适合 RAG 切片与检索）。</p>
 *
 * <h3>注意</h3>
 * <p>旧版 {@code .ppt}（OLE2）格式需要 {@code poi-scratchpad} 依赖，当前未引入，故不支持；
 * 如需支持请在 pom 中加入 {@code poi-scratchpad} 并新增对应解析器。</p>
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
public class PptxDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String extension) {
        return "pptx".equalsIgnoreCase(extension);
    }

    @Override
    public String parse(InputStream inputStream) {
        try (XMLSlideShow ppt = new XMLSlideShow(inputStream)) {
            StringBuilder sb = new StringBuilder(8192);
            int slideNo = 0;
            for (XSLFSlide slide : ppt.getSlides()) {
                slideNo++;
                sb.append("## 幻灯片 ").append(slideNo).append("\n\n");
                for (XSLFShape shape : slide.getShapes()) {
                    if (shape instanceof XSLFTextShape textShape) {
                        String text = textShape.getText();
                        if (text != null && !text.isBlank()) {
                            sb.append(text.trim()).append('\n');
                        }
                    }
                }
                sb.append('\n');
            }
            return sb.toString().replace("\r\n", "\n").replace('\r', '\n').trim();
        } catch (IOException e) {
            throw new BusinessException("PPTX 文档解析失败", e);
        }
    }
}
