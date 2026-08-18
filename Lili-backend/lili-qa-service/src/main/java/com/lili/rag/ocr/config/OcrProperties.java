package com.lili.rag.ocr.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** OCR 识别模块配置（application.yml 的 lili.ocr.*）。 */
@Data
@ConfigurationProperties(prefix = "lili.ocr")
public class OcrProperties {

    /** 可用视觉模型列表 */
    private List<ModelOption> models = new ArrayList<>();

    /** 并行识别线程池与超时 */
    private Executor executor = new Executor();

    /** LLM 二次裁判 */
    private Judge judge = new Judge();

    /** few-shot 示例（来自人工纠错） */
    private FewShot fewShot = new FewShot();

    /** 评分及格线 */
    private int passScore = 60;

    @Data
    public static class ModelOption {
        /** 模型 ID（如 glm-4.6v-flash） */
        private String id;
        private String name;
        /** 模型类型：glm（保持原有视觉模型，不新增） */
        private String type;
        private boolean enabled = true;
        /** OpenAI 兼容端点所需 API Key（预留，当前 GLM 走已有配置） */
        private String apiKey;
        private String baseUrl;
        private Integer maxTokens = 8192;
        private BigDecimal inputPricePerMillion = BigDecimal.ZERO;
        private BigDecimal outputPricePerMillion = BigDecimal.ZERO;
    }

    @Data
    public static class Executor {
        private int corePoolSize = 4;
        private int maxPoolSize = 4;
        private int queueCapacity = 50;
        /** 单个模型识别超时（秒） */
        private int timeoutSeconds = 120;
    }

    @Data
    public static class Judge {
        /** 是否对最优结果做 LLM 二次裁判 */
        private boolean enabled = true;
        /** 分数低于该值时强制裁判（裁判通过可回拉分数） */
        private int minScoreToJudge = 75;
        /** 裁判通过线（0~1） */
        private double passThreshold = 0.8;
        /** 裁判得分在最终分中的权重（其余为规则评分权重） */
        private double weight = 0.3;
    }

    @Data
    public static class FewShot {
        private boolean enabled = true;
        /** 单次识别最多携带的纠错示例数 */
        private int maxExamples = 2;
    }
}
