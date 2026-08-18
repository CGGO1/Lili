package com.lili.rag.ocr.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lili.rag.assistant.support.ChatMedia;
import com.lili.rag.ocr.adapter.OcrModelResult;
import com.lili.rag.ocr.adapter.OcrVisionModelAdapter;
import com.lili.rag.ocr.config.OcrProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * LLM 二次裁判（Self-RAG 思路）：让视觉模型拿着图片/文件逐字段核对提取结果，
 * 输出每字段 present/correct + 整体 score。裁判失败不影响主链路（best-effort）。
 */
@Service
public class OcrJudgeService {

    private static final Logger log = LoggerFactory.getLogger(OcrJudgeService.class);

    private static final String JUDGE_PROMPT = """
            你是 OCR 质量裁判。下面是待识别文件（图片/PDF/Word/Excel 等）和模型已提取的字段结果。
            【提取结果】
            %s

            请逐字段核对文件内容：该字段在文件中是否存在（present）、值是否正确（correct）。
            同时，请指出文件中"确实存在、但模型未提取"的重要字段（例如被漏掉的表格行、
            抬头/地址/联系方式、金额/数量等关键数值、备注/签章），列入 missing 列表；
            不重要的装饰性内容不要列入。
            只输出一个 JSON 对象：
            {"fieldChecks":[{"field":"字段中文名","present":true,"correct":true,"note":"备注"}],
             "missing":["未提取的重要字段名1","未提取的重要字段名2"],
             "score":0.95,"comment":"一句话总结"}
            score 为 0~1，表示整体识别正确率（含召回）。文件中无法确认的字段 correct=false；严禁编造。
            """;

    private final ObjectMapper objectMapper;

    public OcrJudgeService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 裁判结果。 */
    public record JudgeOutcome(boolean passed, int finalScore, String detail) {
    }

    public JudgeOutcome judge(
            List<ChatMedia> media,
            OcrModelResult best,
            int ruleScore,
            OcrVisionModelAdapter judgeAdapter,
            OcrProperties properties) {
        OcrProperties.Judge config = properties.getJudge();
        if (!config.isEnabled() || judgeAdapter == null || best == null
                || best.getResultJson() == null || best.getResultJson().isBlank()) {
            return null;
        }
        try {
            String prompt = JUDGE_PROMPT.formatted(prettyJson(best.getResultJson()));
            OcrModelResult judgeResult = judgeAdapter.recognize(media, prompt, 2048);
            if (!judgeResult.isSuccess() || judgeResult.getResultJson() == null
                    || judgeResult.getResultJson().isBlank()) {
                log.warn("OCR 裁判失败: {}", judgeResult.getErrorMessage());
                return null;
            }
            String raw = judgeResult.getResultJson();
            JsonNode node = objectMapper.readTree(raw);
            double baseScore = node.path("score").asDouble(0.0);
            JsonNode missing = node.path("missing");
            int missingCount = missing.isArray() ? missing.size() : 0;
            // 召回惩罚：每漏一个重要字段扣 0.1（上限 0.5）；只要有漏字段直接判不通过
            double recallPenalty = Math.min(0.5, missingCount * 0.1);
            double score = Math.max(0.0, baseScore - recallPenalty);
            boolean passed = score >= config.getPassThreshold() && missingCount == 0;
            int finalScore = (int) Math.round(
                    (1 - config.getWeight()) * ruleScore + config.getWeight() * score * 100);
            return new JudgeOutcome(passed, finalScore, raw);
        } catch (Exception e) {
            log.error("OCR 裁判异常: {}", e.getMessage(), e);
            return null;
        }
    }

    private String prettyJson(String json) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(objectMapper.readTree(json));
        } catch (Exception e) {
            return json;
        }
    }
}
