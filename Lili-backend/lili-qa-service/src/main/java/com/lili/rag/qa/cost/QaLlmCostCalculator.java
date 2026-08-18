package com.lili.rag.qa.cost;

import com.lili.rag.metrics.cost.LlmCostCalculator;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * QA 服务本地的 LLM 费用计算器（镜像 lili-metrics-service 的 LlmCostCalculatorImpl）。
 *
 * <p>qa 不扫描 metrics-service 的 Bean（且未依赖该模块），而 QaService 需要注入一个
 * {@link LlmCostCalculator} 来计算调用成本。成本计算是纯函数、无外部依赖，因此这里
 * 自包含实现一份，避免为了一个工具类把整个 metrics-service 拉进 qa 的 classpath。</p>
 */
@Component
public class QaLlmCostCalculator implements LlmCostCalculator {

    /**
     * 模型费率配置：每千 token 的费用（元）
     * key: modelName, value: [inputPricePerKToken, outputPricePerKToken]
     */
    private final Map<String, BigDecimal[]> modelPricing = new ConcurrentHashMap<>();

    // 每千 token 默认费率
    private static final BigDecimal DEFAULT_INPUT_PRICE = new BigDecimal("0.0008");
    private static final BigDecimal DEFAULT_OUTPUT_PRICE = new BigDecimal("0.002");
    private static final BigDecimal THOUSAND = new BigDecimal("1000");

    public QaLlmCostCalculator() {
        // 与 metrics-service 默认费率保持一致
        // 当前主力模型
        modelPricing.put("deepseek-v4-flash", new BigDecimal[]{
                new BigDecimal("0.0008"), new BigDecimal("0.002")
        });
        // 智谱免费视觉模型，费用为 0
        modelPricing.put("glm-4.6v-flash", new BigDecimal[]{
                BigDecimal.ZERO, BigDecimal.ZERO
        });
    }

    @Override
    public BigDecimal calculate(String modelName, int promptTokens, int completionTokens) {
        BigDecimal[] pricing = modelPricing.getOrDefault(
                modelName, new BigDecimal[]{DEFAULT_INPUT_PRICE, DEFAULT_OUTPUT_PRICE}
        );

        BigDecimal inputCost = pricing[0]
                .multiply(BigDecimal.valueOf(promptTokens))
                .divide(THOUSAND, 6, RoundingMode.HALF_UP);

        BigDecimal outputCost = pricing[1]
                .multiply(BigDecimal.valueOf(completionTokens))
                .divide(THOUSAND, 6, RoundingMode.HALF_UP);

        return inputCost.add(outputCost);
    }
}
