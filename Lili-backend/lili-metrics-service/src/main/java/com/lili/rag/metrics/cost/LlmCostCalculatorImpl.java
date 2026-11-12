package com.lili.rag.metrics.cost;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class LlmCostCalculatorImpl implements LlmCostCalculator {

    /**
     * 模型费率配置：每千 token 的费用（元）
     * key: modelName, value: [inputPricePerKToken, outputPricePerKToken]
     */
    private final Map<String, BigDecimal[]> modelPricing = new ConcurrentHashMap<>();

    // 全部云端模型均为智谱免费档，默认费率为 0
    private static final BigDecimal DEFAULT_INPUT_PRICE = BigDecimal.ZERO;
    private static final BigDecimal DEFAULT_OUTPUT_PRICE = BigDecimal.ZERO;
    private static final BigDecimal THOUSAND = new BigDecimal("1000");

    public LlmCostCalculatorImpl() {
        // 初始化默认费率（可后续通过配置文件或数据库加载）
        // 智谱免费文本/视觉模型，费用为 0
        modelPricing.put("glm-4.7-flash", new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
        modelPricing.put("glm-4.6v-flash", new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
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
