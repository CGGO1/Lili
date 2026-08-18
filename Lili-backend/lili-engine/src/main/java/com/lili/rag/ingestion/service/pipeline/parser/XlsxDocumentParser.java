package com.lili.rag.ingestion.service.pipeline.parser;

import com.lili.rag.common.exception.BusinessException;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Excel 文档解析器，基于 Apache POI，同时支持 {@code .xlsx}（OOXML）与 {@code .xls}（OLE2）。
 *
 * <h3>解析策略</h3>
 * <p>遍历每个工作表，工作表名作为二级标题（{@code ## 工作表名}）；每个工作表渲染为一段
 * GitHub Flavored Markdown 表格（含表头分隔行 {@code | --- |}），以便前端 Markdown 渲染器
 * 能正确呈现为可视化表格。使用 {@link DataFormatter} 输出单元格的显示文本（自动处理数字、
 * 日期、布尔、公式缓存值），保证和 Excel 中看到的文本一致。</p>
 *
 * <h3>表头约定</h3>
 * <p>表头统一使用「列1 / 列2 / …」通用列名，所有数据行（含 Excel 中的首行）均作为表格数据呈现，
 * 避免把普通数据行误识别为表头而丢失信息。</p>
 *
 * <h3>异常处理</h3>
 * <p>若文件既不是合法 {@code .xlsx} 也不是 {@code .xls}，抛出包含明确提示的
 * {@link BusinessException}。</p>
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
public class XlsxDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String extension) {
        return "xlsx".equalsIgnoreCase(extension) || "xls".equalsIgnoreCase(extension);
    }

    @Override
    public String parse(InputStream inputStream) {
        byte[] bytes;
        try {
            bytes = inputStream.readAllBytes();
        } catch (IOException e) {
            throw new BusinessException("Excel 文档读取失败", e);
        }

        try (Workbook workbook = openWorkbook(bytes)) {
            DataFormatter formatter = new DataFormatter();
            StringBuilder sb = new StringBuilder(8192);
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                if (sheet == null) continue;
                String sheetName = sheet.getSheetName() == null ? "Sheet" + (s + 1) : sheet.getSheetName();
                sb.append("## ").append(sheetName).append("\n\n");

                // 收集本表所有有数据的行，并对齐到最大列数
                List<List<String>> rows = new ArrayList<>();
                int maxCols = 0;
                for (Row row : sheet) {
                    if (row == null) continue;
                    List<String> cells = new ArrayList<>();
                    boolean hasData = false;
                    for (int c = 0; c <= row.getLastCellNum(); c++) {
                        String value = cleanCell(row.getCell(c) == null ? "" : formatter.formatCellValue(row.getCell(c)));
                        if (!value.isEmpty()) hasData = true;
                        cells.add(value);
                    }
                    if (hasData) {
                        rows.add(cells);
                        maxCols = Math.max(maxCols, cells.size());
                    }
                }

                if (rows.isEmpty()) {
                    sb.append("*(空表)*\n\n");
                    continue;
                }

                // 表头：通用列名
                sb.append('|');
                for (int c = 0; c < maxCols; c++) {
                    sb.append(" 列").append(c + 1).append(" |");
                }
                sb.append('\n');
                // 分隔行（GFM 表格必需）
                sb.append('|');
                for (int c = 0; c < maxCols; c++) {
                    sb.append(" --- |");
                }
                sb.append('\n');
                // 数据行
                for (List<String> cells : rows) {
                    sb.append('|');
                    for (int c = 0; c < maxCols; c++) {
                        String v = c < cells.size() ? cells.get(c) : "";
                        sb.append(' ').append(v).append(" |");
                    }
                    sb.append('\n');
                }
                sb.append('\n');
            }
            return sb.toString().replace("\r\n", "\n").replace('\r', '\n').trim();
        } catch (BusinessException e) {
            throw e;
        } catch (IOException e) {
            throw new BusinessException("Excel 文档解析失败", e);
        }
    }

    /**
     * 清洗单元格文本，避免破坏 Markdown 表格：去除换行、转义竖线、首尾去空。
     */
    private String cleanCell(String raw) {
        if (raw == null) return "";
        return raw.replace("\r", " ").replace("\n", " ").replace("|", "\\|").trim();
    }

    /**
     * 先尝试按 {@code .xlsx}（OOXML）打开；失败再回退到 {@code .xls}（OLE2）。
     */
    private Workbook openWorkbook(byte[] bytes) {
        try {
            return new XSSFWorkbook(new ByteArrayInputStream(bytes));
        } catch (Exception xlsxFail) {
            try {
                return new HSSFWorkbook(new ByteArrayInputStream(bytes));
            } catch (IOException e) {
                throw new BusinessException("无效的 Excel 文件：不是合法的 .xlsx / .xls 文档", e);
            } catch (Exception xlsFail) {
                throw new BusinessException("无效的 Excel 文件：不是合法的 .xlsx / .xls 文档", xlsxFail);
            }
        }
    }
}
