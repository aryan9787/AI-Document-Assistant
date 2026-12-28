package com.docassistant.ai;

import com.docassistant.config.AppProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Component
public class CostCalculator {

    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");

    private final AppProperties properties;

    public CostCalculator(AppProperties properties) {
        this.properties = properties;
    }

    public BigDecimal estimateEmbeddingCostUsd(String providerName, int inputTokens) {
        if (!"BEDROCK".equalsIgnoreCase(providerName) || inputTokens <= 0) {
            return BigDecimal.ZERO.setScale(8, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(inputTokens)
                .multiply(properties.getAi().getEmbeddingPricePer1mTokensUsd())
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
    }

    public BigDecimal estimateAnswerCostUsd(String providerName, int inputTokens, int outputTokens) {
        if (!"BEDROCK".equalsIgnoreCase(providerName)) {
            return BigDecimal.ZERO.setScale(8, RoundingMode.HALF_UP);
        }
        BigDecimal inCost = BigDecimal.valueOf(Math.max(0, inputTokens))
                .multiply(properties.getAi().getAnswerInputPricePer1mTokensUsd())
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        BigDecimal outCost = BigDecimal.valueOf(Math.max(0, outputTokens))
                .multiply(properties.getAi().getAnswerOutputPricePer1mTokensUsd())
                .divide(ONE_MILLION, 8, RoundingMode.HALF_UP);
        return inCost.add(outCost).setScale(8, RoundingMode.HALF_UP);
    }
}
