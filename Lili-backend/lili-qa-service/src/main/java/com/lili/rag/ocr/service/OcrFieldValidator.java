package com.lili.rag.ocr.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lili.rag.ocr.model.entity.OcrFieldDefEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * OCR 结果通用校验（无任何单据类型假设）：
 * 1) JSON 合法性；2) 通用识别（无字段池）：只检查是否提取到内容；
 * 3) 有字段池（可选配置）时：必填完整性 + 类型/枚举/日期格式。
 */
@Service
public class OcrFieldValidator {

    private static final Pattern DATE_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    private final ObjectMapper objectMapper;

    public OcrFieldValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 校验结果。 */
    public record ValidationResult(
            boolean validJson,
            List<OcrModelResultIssue> issues,
            int requiredTotal,
            int requiredFilled) {
    }

    /** 校验问题。 */
    public record OcrModelResultIssue(String field, String code, String message) {
    }

    public ValidationResult validate(String resultJson, List<OcrFieldDefEntity> fields) {
        JsonNode root;
        try {
            root = objectMapper.readTree(resultJson);
        } catch (Exception e) {
            return new ValidationResult(
                    false,
                    List.of(new OcrModelResultIssue("", "INVALID_JSON", "返回结果不是合法 JSON")),
                    0, 0);
        }
        if (root == null || !root.isObject()) {
            return new ValidationResult(
                    false,
                    List.of(new OcrModelResultIssue("", "INVALID_JSON", "返回结果不是 JSON 对象")),
                    0, 0);
        }

        List<OcrModelResultIssue> issues = new ArrayList<>();
        Map<String, OcrFieldDefEntity> rootDefs = new HashMap<>();
        for (OcrFieldDefEntity field : fields) {
            if (field.getParentId() == null) {
                rootDefs.put(field.getFieldCode(), field);
            }
        }

        // 通用识别（字段池为空）：无固定必填，只校验是否提取到内容
        if (rootDefs.isEmpty()) {
            if (root.isEmpty()) {
                issues.add(new OcrModelResultIssue("", "EMPTY_RESULT", "未提取到任何字段"));
            }
            return new ValidationResult(true, issues, 0, 0);
        }

        int requiredTotal = 0;
        int requiredFilled = 0;
        for (OcrFieldDefEntity def : rootDefs.values()) {
            // 模型输出 key 为中文（字段中文名），用 fieldName 取值
            JsonNode node = root.get(def.getFieldName());
            if (Boolean.TRUE.equals(def.getRequired())) {
                requiredTotal++;
                if (isFilled(node)) {
                    requiredFilled++;
                } else {
                    issues.add(new OcrModelResultIssue(
                            def.getFieldCode(), "REQUIRED_MISSING",
                            "必填字段缺失或为空：" + def.getFieldName()));
                }
            }
            validateField(def, node, "root." + def.getFieldCode(), issues);
        }

        return new ValidationResult(true, issues, requiredTotal, requiredFilled);
    }

    private void validateField(
            OcrFieldDefEntity def,
            JsonNode node,
            String path,
            List<OcrModelResultIssue> issues) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return;
        }
        String type = def.getFieldType() == null ? "string" : def.getFieldType();
        switch (type) {
            case "string", "date", "enum" -> {
                if (!node.isTextual()) {
                    issues.add(new OcrModelResultIssue(def.getFieldCode(), "TYPE_MISMATCH",
                            path + " 应为字符串"));
                } else if ("date".equals(type) && !DATE_PATTERN.matcher(node.asText()).matches()) {
                    issues.add(new OcrModelResultIssue(def.getFieldCode(), "DATE_INVALID",
                            path + " 日期格式应为 YYYY-MM-DD，实际: " + node.asText()));
                } else if ("enum".equals(type) && !inEnum(def, node.asText())) {
                    issues.add(new OcrModelResultIssue(def.getFieldCode(), "ENUM_INVALID",
                            path + " 不在枚举范围内: " + node.asText()));
                }
            }
            case "number" -> {
                if (!node.isNumber()) {
                    issues.add(new OcrModelResultIssue(def.getFieldCode(), "TYPE_MISMATCH",
                            path + " 应为数字"));
                }
            }
            case "array" -> {
                if (!node.isArray()) {
                    issues.add(new OcrModelResultIssue(def.getFieldCode(), "TYPE_MISMATCH",
                            path + " 应为数组"));
                }
            }
            case "object" -> {
                if (!node.isObject()) {
                    issues.add(new OcrModelResultIssue(def.getFieldCode(), "TYPE_MISMATCH",
                            path + " 应为对象"));
                }
            }
            case "boolean" -> {
                if (!node.isBoolean()) {
                    issues.add(new OcrModelResultIssue(def.getFieldCode(), "TYPE_MISMATCH",
                            path + " 应为布尔值"));
                }
            }
            default -> {
                // 未知类型不校验
            }
        }
    }

    private boolean isFilled(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return false;
        }
        if (node.isTextual()) {
            return StringUtils.hasText(node.asText());
        }
        if (node.isNumber()) {
            return true;
        }
        if (node.isArray()) {
            return !node.isEmpty();
        }
        return node.isBoolean() || node.isObject();
    }

    private boolean inEnum(OcrFieldDefEntity def, String value) {
        if (!StringUtils.hasText(def.getEnumValues())) {
            return true;
        }
        try {
            JsonNode values = objectMapper.readTree(def.getEnumValues());
            if (values.isArray()) {
                for (JsonNode candidate : values) {
                    if (candidate.isTextual() && candidate.asText().equalsIgnoreCase(value.trim())) {
                        return true;
                    }
                }
            }
        } catch (Exception e) {
            return true; // 枚举配置损坏时放行
        }
        return false;
    }
}
