package com.lili.rag.ingestion.service.pipeline.parser;

import com.lili.rag.common.exception.BusinessException;
import org.apache.poi.hslf.usermodel.HSLFShape;
import org.apache.poi.hslf.usermodel.HSLFSlide;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.hslf.usermodel.HSLFTextShape;

import java.io.IOException;
import java.io.InputStream;

/**
 * 老版 PPT 文档解析器，基于 Apache POI HSLF（OLE2 复合文档格式）。
 *
 * <h3>解析策略</h3>
 * <p>每张幻灯片作为独立小节（{@code ## 幻灯片 N}），提取其中所有文本形状
 * 的文本内容，按出现顺序输出。图片、图表等非文本元素忽略，适合 RAG 切片与预览。
 * 输出格式与 {@code PptxDocumentParser} 一致，前端复用同一套幻灯片卡片渲染。</p>
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
public class PptDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String extension) {
        return "ppt".equalsIgnoreCase(extension);
    }

    @Override
    public String parse(InputStream inputStream) {
        try (HSLFSlideShow ppt = new HSLFSlideShow(inputStream)) {
            StringBuilder sb = new StringBuilder(8192);
            int slideNo = 0;
            for (HSLFSlide slide : ppt.getSlides()) {
                slideNo++;
                sb.append("## 幻灯片 ").append(slideNo).append("\n\n");
                for (HSLFShape shape : slide.getShapes()) {
                    if (shape instanceof HSLFTextShape textShape) {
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
            throw new BusinessException("PPT 文档解析失败", e);
        }
    }
}
