package com.lili.rag.ocr.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lili.rag.ocr.config.OcrProperties;
import com.lili.rag.ocr.mapper.OcrCorrectionMapper;
import com.lili.rag.ocr.model.entity.OcrCorrectionEntity;
import com.lili.rag.ocr.model.entity.OcrFieldDefEntity;
import com.lili.rag.ocr.model.entity.OcrPromptTemplateEntity;
import com.lili.rag.ocr.model.entity.OcrSchemaEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * OCR Prompt 组装：前导语（角色）+ 任务描述 + JSON 模板/参考 + few-shot 示例（来自人工纠错）+ 输出红线。
 * 通用识别（字段池为空）时结构由模型按内容自由组织；配置了字段池时按字段描述 + 模板输出。
 * 遵循 Lili 提示词工程的最佳实践：规则 → 示例 → 任务。
 */
@Service
public class OcrPromptBuilder {

    private static final String OUTPUT_RULES = """
            输出红线：
            1. 只输出一个 JSON 对象，不要 Markdown 代码块、注释或解释；
            2. 输出 JSON 的 key 必须使用中文名，value 为对应字段的值；禁止用英文、拼音或编号当 key；
            3. 图片中不存在的字段：通用识别场景直接省略不输出；固定结构模板场景字符串输出 ""、数字输出 0、数组输出 []。严禁编造；
            4. 日期统一 YYYY-MM-DD；
            5. 若图片中本身存在勾稽不一致，按图片原文提取，不要“修正”数字；
            6. 可在 JSON 中额外输出 "confidence"（0~1，你对本次提取的整体把握度）。
            """;

    /** 通用识别（无固定字段池）任务描述：结构由内容决定，key 一律中文，强调"提取全部信息、不遗漏、不串字段"。 */
    private static final String GENERIC_TASK = """
            【任务】
            请尽可能完整地把图片/文档中的信息提取为一个 JSON 对象。要求：
            - 提取图片中"所有可见"的字段与内容，不要只挑所谓"关键"字段而遗漏其余：
              抬头/标题、各方名称与地址、联系方式、单号、日期、表格的每一行、备注、签章、
              页脚小字等都要尽量提取；
            - key 一律使用中文（如 单据类型、单据编号、开票日期、买方、卖方、品名、数量、金额、备注）；
            - value 为对应字段的值；数字用数字类型、日期用 YYYY-MM-DD、金额不要带货币符号或千分位；
            - 结构不固定：单页信息少用扁平对象；多行同类信息（如商品清单、检验项目、尺码明细）
              必须逐行提取为数组，不要合并、不要只取首行或抽样；
            - 每个字段独立提取，禁止把一个值复制到多个不相关的字段
              （例如"总计/总金额"不能等于"数量"，应分别计算）；
            - 图片中确实不存在的信息不要编造，也不要输出空字段。
            """;

    private final OcrCorrectionMapper correctionMapper;
    private final ObjectMapper objectMapper;
    private final OcrProperties properties;

    public OcrPromptBuilder(
            OcrCorrectionMapper correctionMapper,
            ObjectMapper objectMapper,
            OcrProperties properties) {
        this.correctionMapper = correctionMapper;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public String build(
            OcrPromptTemplateEntity template,
            OcrSchemaEntity schema,
            List<OcrFieldDefEntity> fields) {
        StringBuilder sb = new StringBuilder();
        // 字段池为空 = 通用识别：无固定结构，由模型按内容自由提取（key 中文）
        boolean generic = fields == null || fields.isEmpty();

        if (template.getPreamble() != null && !template.getPreamble().isBlank()) {
            sb.append(template.getPreamble().trim()).append("\n\n");
        }

        if (generic) {
            sb.append(GENERIC_TASK).append("\n\n");
        } else {
            sb.append("【任务】\n");
            sb.append("请从图片/文档中提取以下字段，并按给定 JSON 结构返回（JSON 的 key 使用中文名）：\n\n");
            sb.append(buildFieldDescriptions(fields)).append("\n\n");
        }

        if (schema != null && StringUtils.hasText(schema.getJsonTemplate())) {
            if (generic) {
                sb.append("【JSON 输出参考】（仅为\"格式示意\"，不限制你要提取的字段集合；"
                        + "请按图片实际内容自由组织，key 用中文，实际字段可能远多于或少于示例）：\n");
            } else {
                sb.append("【JSON 输出结构】（严格按此结构返回，可省略未知字段的默认值）：\n");
            }
            sb.append(schema.getJsonTemplate().trim()).append("\n\n");
        }

        if (template.getRules() != null && !template.getRules().isBlank()) {
            sb.append(template.getRules().trim()).append("\n\n");
        }

        // 通用识别（无固定字段池）不注入 few-shot：历史纠错示例多为特定单据（如订单），
        // 作为示例会限制模型对"任意文档"的自由提取，反而造成漏字段。固定结构模板场景才注入。
        appendFewShotExamples(sb, generic);

        sb.append(OUTPUT_RULES).append("\n");
        return sb.toString();
    }

    private String buildFieldDescriptions(List<OcrFieldDefEntity> fields) {
        StringBuilder sb = new StringBuilder();
        for (OcrFieldDefEntity field : fields) {
            if (field.getParentId() != null) {
                continue; // 嵌套字段在数组说明中体现
            }
            sb.append("- ").append(field.getFieldName());
            if (Boolean.TRUE.equals(field.getRequired())) {
                sb.append("，必填");
            }
            if (StringUtils.hasText(field.getFieldDesc())) {
                sb.append("：").append(field.getFieldDesc().trim());
            }
            if ("enum".equals(field.getFieldType()) && StringUtils.hasText(field.getEnumValues())) {
                sb.append("，可选值：").append(field.getEnumValues().trim());
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    private void appendFewShotExamples(StringBuilder sb, boolean generic) {
        // 通用识别不注入 few-shot：避免历史特定单据（如订单）的纠错示例限制自由提取。
        if (generic || !properties.getFewShot().isEnabled()) {
            return;
        }
        List<OcrCorrectionEntity> examples = correctionMapper.selectRecentExamples(
                Math.max(1, properties.getFewShot().getMaxExamples()));
        if (examples.isEmpty()) {
            return;
        }
        sb.append("【正确输出示例】（来自人工核对的识别结果，字段值仅为格式示范）：\n");
        for (OcrCorrectionEntity example : examples) {
            try {
                Object parsed = objectMapper.readValue(example.getCorrectedData(), Object.class);
                sb.append(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(parsed)).append("\n");
            } catch (JsonProcessingException e) {
                // 跳过损坏示例
            }
        }
        sb.append("\n");
    }
}
