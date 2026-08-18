package com.lili.rag.ocr.service;

import com.lili.rag.ocr.config.OcrProperties;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/**
 * 综合评分（通用识别，无单据类型假设）：
 * 字段完整性 40 + 格式规范性 30 + 模型置信度 30，满分 100。
 */
@Service
public class OcrScoringService {

    private final OcrProperties properties;

    public OcrScoringService(OcrProperties properties) {
        this.properties = properties;
    }

    public int score(OcrFieldValidator.ValidationResult validation, BigDecimal confidence) {
        if (!validation.validJson()) {
            return 0;
        }
        // 通用识别空结果（未提取到任何字段）直接不及格
        if (validation.issues().stream().anyMatch(i -> "EMPTY_RESULT".equals(i.code()))) {
            return 0;
        }
        int completeness = validation.requiredTotal() == 0
                ? 40
                : (int) Math.round(40.0 * validation.requiredFilled() / validation.requiredTotal());

        long formatIssues = validation.issues().stream()
                .filter(i -> "TYPE_MISMATCH".equals(i.code())
                        || "ENUM_INVALID".equals(i.code())
                        || "DATE_INVALID".equals(i.code())
                        || "REQUIRED_MISSING".equals(i.code()))
                .count();
        int format = (int) Math.max(0, 30 - formatIssues * 6);

        double conf = confidence != null ? confidence.doubleValue() : 0.6;
        int confidenceScore = (int) Math.round(30 * Math.max(0, Math.min(1, conf)));

        return Math.min(100, completeness + format + confidenceScore);
    }

    public boolean passed(int score) {
        return score >= properties.getPassScore();
    }
}
