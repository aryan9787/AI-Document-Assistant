package com.docassistant.ai;

import com.docassistant.api.error.ApiException;
import com.docassistant.config.AppProperties;
import com.docassistant.usage.UsageLogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Single choke point for all AI calls:
 * - Supports three modes via app.ai.provider:
 *   1. "auto"    : Uses AWS Bedrock when enabled, credentials exist, and Bedrock is accessible;
 *                  automatically falls back to MockAiProvider otherwise (with a cooldown window).
 *   2. "bedrock" : Strict AWS Bedrock mode; enforces the emergency kill switch (503 BEDROCK_DISABLED).
 *   3. "mock"    : Deterministic local MockAiProvider ($0 cost, used for tests/CI).
 * - Logs token counts, latency, actual provider used, and estimated USD cost (never document text or secrets).
 */
@Service
public class AiGateway {

    public static final String PROVIDER_BEDROCK = "BEDROCK";
    public static final String PROVIDER_MOCK = "MOCK";

    private static final Logger log = LoggerFactory.getLogger(AiGateway.class);

    private final AppProperties properties;
    private final MockAiProvider mockAiProvider;
    private final BedrockAiProvider bedrockAiProvider;
    private final CostCalculator costCalculator;
    private final UsageLogService usageLogService;

    private volatile Instant bedrockCooldownUntil = Instant.EPOCH;

    public AiGateway(
            AppProperties properties,
            MockAiProvider mockAiProvider,
            BedrockAiProvider bedrockAiProvider,
            CostCalculator costCalculator,
            UsageLogService usageLogService
    ) {
        this.properties = properties;
        this.mockAiProvider = mockAiProvider;
        this.bedrockAiProvider = bedrockAiProvider;
        this.costCalculator = costCalculator;
        this.usageLogService = usageLogService;
    }

    public boolean isAutoMode() {
        return "auto".equalsIgnoreCase(properties.getAi().getProvider());
    }

    public boolean isStrictBedrockMode() {
        return "bedrock".equalsIgnoreCase(properties.getAi().getProvider());
    }

    /**
     * Returns whether Bedrock should currently be attempted based on config, credentials, and cooldown.
     */
    public boolean shouldAttemptBedrock() {
        if (isStrictBedrockMode()) {
            if (!properties.getAi().isBedrockEnabled()) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "BEDROCK_DISABLED",
                        "AWS Bedrock calls are currently disabled by server configuration.");
            }
            return true;
        }
        if (isAutoMode()) {
            if (!properties.getAi().isBedrockEnabled()) {
                return false;
            }
            if (isInFallbackCooldown()) {
                return false;
            }
            return bedrockAiProvider.hasConfiguredCredentials();
        }
        return false;
    }

    public String preferredEmbeddingModelId() {
        return shouldAttemptBedrock() ? bedrockAiProvider.embeddingModelId() : mockAiProvider.embeddingModelId();
    }

    public String embeddingModelIdForProvider(String providerName) {
        return PROVIDER_BEDROCK.equalsIgnoreCase(providerName)
                ? bedrockAiProvider.embeddingModelId()
                : mockAiProvider.embeddingModelId();
    }

    public String activeProviderName() {
        return shouldAttemptBedrock() ? PROVIDER_BEDROCK : PROVIDER_MOCK;
    }

    public void resetFallbackCooldown() {
        bedrockCooldownUntil = Instant.EPOCH;
    }

    public EmbedOutcome embed(UUID sessionId, String operation, String text) {
        if (isStrictBedrockMode()) {
            // Enforces kill switch immediately
            shouldAttemptBedrock();
            return runEmbed(sessionId, operation, text, bedrockAiProvider, false);
        }
        if (isAutoMode()) {
            if (shouldAttemptBedrock()) {
                try {
                    return runEmbed(sessionId, operation, text, bedrockAiProvider, false);
                } catch (RuntimeException ex) {
                    activateFallbackCooldown(operation, ex);
                    return runEmbed(sessionId, operation, text, mockAiProvider, true);
                }
            }
            boolean fallbackUsed = properties.getAi().isBedrockEnabled();
            return runEmbed(sessionId, operation, text, mockAiProvider, fallbackUsed);
        }
        return runEmbed(sessionId, operation, text, mockAiProvider, false);
    }

    /**
     * Explicitly embeds with MockAiProvider (used when matching query vectors to MOCK-indexed documents).
     */
    public EmbedOutcome embedWithMock(UUID sessionId, String operation, String text, boolean fallbackUsed) {
        return runEmbed(sessionId, operation, text, mockAiProvider, fallbackUsed);
    }

    public AnswerOutcome generateAnswer(UUID sessionId, String systemPrompt, String userPrompt) {
        if (isStrictBedrockMode()) {
            shouldAttemptBedrock();
            return runAnswer(sessionId, systemPrompt, userPrompt, bedrockAiProvider, false);
        }
        if (isAutoMode()) {
            if (shouldAttemptBedrock()) {
                try {
                    return runAnswer(sessionId, systemPrompt, userPrompt, bedrockAiProvider, false);
                } catch (RuntimeException ex) {
                    activateFallbackCooldown("ANSWER", ex);
                    return runAnswer(sessionId, systemPrompt, userPrompt, mockAiProvider, true);
                }
            }
            boolean fallbackUsed = properties.getAi().isBedrockEnabled();
            return runAnswer(sessionId, systemPrompt, userPrompt, mockAiProvider, fallbackUsed);
        }
        return runAnswer(sessionId, systemPrompt, userPrompt, mockAiProvider, false);
    }

    private EmbedOutcome runEmbed(
            UUID sessionId,
            String operation,
            String text,
            AiProvider provider,
            boolean fallbackUsed
    ) {
        long startNanos = System.nanoTime();
        AiProvider.EmbeddingResult result = provider.embed(text);
        int latencyMs = (int) ((System.nanoTime() - startNanos) / 1_000_000L);

        BigDecimal cost = costCalculator.estimateEmbeddingCostUsd(provider.providerName(), result.inputTokens());
        usageLogService.record(sessionId, operation, provider.providerName(), result.modelId(),
                result.inputTokens(), 0, cost, false, latencyMs);

        log.info("AI {} completed: provider={} model={} fallback={} inputTokens={} costUsd={} latencyMs={}",
                operation, provider.providerName(), result.modelId(), fallbackUsed, result.inputTokens(), cost, latencyMs);
        return new EmbedOutcome(result, provider.providerName(), fallbackUsed);
    }

    private AnswerOutcome runAnswer(
            UUID sessionId,
            String systemPrompt,
            String userPrompt,
            AiProvider provider,
            boolean fallbackUsed
    ) {
        int maxOutputTokens = properties.getAi().getMaxOutputTokens();
        long startNanos = System.nanoTime();
        AiProvider.AnswerResult result = provider.generateAnswer(systemPrompt, userPrompt, maxOutputTokens);
        int latencyMs = (int) ((System.nanoTime() - startNanos) / 1_000_000L);

        BigDecimal cost = costCalculator.estimateAnswerCostUsd(
                provider.providerName(), result.inputTokens(), result.outputTokens());
        usageLogService.record(sessionId, "ANSWER", provider.providerName(), result.modelId(),
                result.inputTokens(), result.outputTokens(), cost, false, latencyMs);

        log.info("AI ANSWER completed: provider={} model={} fallback={} inputTokens={} outputTokens={} costUsd={} latencyMs={}",
                provider.providerName(), result.modelId(), fallbackUsed,
                result.inputTokens(), result.outputTokens(), cost, latencyMs);
        return new AnswerOutcome(result, provider.providerName(), fallbackUsed);
    }

    private boolean isInFallbackCooldown() {
        return Instant.now().isBefore(bedrockCooldownUntil);
    }

    private void activateFallbackCooldown(String operation, RuntimeException ex) {
        int cooldownSeconds = Math.max(10, properties.getAi().getBedrockFallbackCooldownSeconds());
        bedrockCooldownUntil = Instant.now().plusSeconds(cooldownSeconds);
        log.warn("AWS Bedrock unavailable during {} ({}); falling back to MockAiProvider for {}s.",
                operation, ex.getMessage(), cooldownSeconds);
    }

    public record EmbedOutcome(
            AiProvider.EmbeddingResult result,
            String providerUsed,
            boolean fallbackUsed
    ) {
    }

    public record AnswerOutcome(
            AiProvider.AnswerResult result,
            String providerUsed,
            boolean fallbackUsed
    ) {
    }
}
