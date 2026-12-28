package com.docassistant.qa;

import com.docassistant.ai.AiGateway;
import com.docassistant.api.dto.CitationDto;
import com.docassistant.api.dto.QuestionResponse;
import com.docassistant.api.error.ApiException;
import com.docassistant.config.AppProperties;
import com.docassistant.document.EmbeddingCacheService;
import com.docassistant.document.PdfValidator;
import com.docassistant.ratelimit.RateLimitService;
import com.docassistant.session.SessionService;
import com.docassistant.usage.UsageLogService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class QuestionAnsweringService {

    private final RateLimitService rateLimitService;
    private final SessionService sessionService;
    private final ChunkRetrievalService retrievalService;
    private final EmbeddingCacheService embeddingCacheService;
    private final AnswerCacheService answerCacheService;
    private final PromptBuilder promptBuilder;
    private final AiGateway aiGateway;
    private final UsageLogService usageLogService;
    private final AppProperties properties;

    public QuestionAnsweringService(
            RateLimitService rateLimitService,
            SessionService sessionService,
            ChunkRetrievalService retrievalService,
            EmbeddingCacheService embeddingCacheService,
            AnswerCacheService answerCacheService,
            PromptBuilder promptBuilder,
            AiGateway aiGateway,
            UsageLogService usageLogService,
            AppProperties properties
    ) {
        this.rateLimitService = rateLimitService;
        this.sessionService = sessionService;
        this.retrievalService = retrievalService;
        this.embeddingCacheService = embeddingCacheService;
        this.answerCacheService = answerCacheService;
        this.promptBuilder = promptBuilder;
        this.aiGateway = aiGateway;
        this.usageLogService = usageLogService;
        this.properties = properties;
    }

    public QuestionResponse ask(UUID sessionId, String ipHash, String rawQuestion) {
        // 1. Validate ready documents & check rate limits BEFORE any AI call
        if (!retrievalService.hasReadyDocuments(sessionId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NO_READY_DOCUMENTS",
                    "Please upload a PDF and wait for it to become READY before asking questions.");
        }
        rateLimitService.consumeQuestionQuota(ipHash);

        return executeQuestion(sessionId, rawQuestion, true);
    }

    /**
     * Used by the internal local evaluation command so evaluation never consumes public quotas
     * and can compare cached vs uncached AI call counts cleanly.
     */
    public QuestionResponse askForEvaluation(UUID sessionId, String rawQuestion, boolean useCache) {
        if (!retrievalService.hasReadyDocuments(sessionId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NO_READY_DOCUMENTS",
                    "Evaluation session has no READY documents.");
        }
        return executeQuestion(sessionId, rawQuestion, useCache);
    }

    private QuestionResponse executeQuestion(UUID sessionId, String rawQuestion, boolean useCache) {
        long startNanos = System.nanoTime();
        String question = rawQuestion.trim();
        long docVersion = sessionService.getDocVersion(sessionId);
        String normalizedQuestion = question.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        String questionHash = PdfValidator.sha256Hex(normalizedQuestion.getBytes(StandardCharsets.UTF_8));

        // 2. Check per-session, doc-versioned answer cache
        if (useCache) {
            Optional<AnswerCacheService.CachedAnswer> cached = answerCacheService.find(sessionId, docVersion, questionHash);
            if (cached.isPresent()) {
                long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
                AnswerCacheService.CachedAnswer hit = cached.get();
                String cachedProvider = hit.aiProvider() != null ? hit.aiProvider() : AiGateway.PROVIDER_MOCK;
                String cachedModel = AiGateway.PROVIDER_BEDROCK.equalsIgnoreCase(cachedProvider)
                        ? properties.getAi().getAnswerModelId()
                        : "mock-answer-v1";
                usageLogService.record(sessionId, "ANSWER", cachedProvider,
                        cachedModel, 0, 0, BigDecimal.ZERO, true, (int) latencyMs);
                double topSim = hit.citations().isEmpty() ? 0.0 : hit.citations().get(0).similarity();
                return new QuestionResponse(
                        hit.answerText(),
                        hit.citations(),
                        hit.refused(),
                        true,
                        topSim,
                        latencyMs,
                        cachedProvider,
                        hit.fallbackUsed()
                );
            }
        }

        // 3. Embed question in matching vector space(s) of this session's READY documents
        List<String> readyProviders = retrievalService.findReadyDocumentProviders(sessionId);
        int topK = properties.getAi().getTopK();
        List<ChunkRetrievalService.RetrievedChunk> retrieved = new ArrayList<>();
        String retrievalProviderUsed = AiGateway.PROVIDER_MOCK;
        boolean retrievalFallbackUsed = false;

        boolean hasBedrockDocs = readyProviders.contains(AiGateway.PROVIDER_BEDROCK);
        boolean hasMockDocs = readyProviders.contains(AiGateway.PROVIDER_MOCK) || readyProviders.isEmpty();

        if (hasBedrockDocs) {
            EmbeddingCacheService.CachedEmbedding queryEmb =
                    embeddingCacheService.getOrCompute(sessionId, "EMBED_QUERY", question, useCache, false);
            retrievalProviderUsed = queryEmb.providerUsed();
            retrievalFallbackUsed = queryEmb.fallbackUsed();
            if (AiGateway.PROVIDER_BEDROCK.equals(queryEmb.providerUsed())) {
                retrieved.addAll(retrievalService.retrieveTopK(sessionId, queryEmb.vector(), AiGateway.PROVIDER_BEDROCK, topK));
            }
        }

        if (hasMockDocs) {
            EmbeddingCacheService.CachedEmbedding mockQueryEmb =
                    embeddingCacheService.getOrCompute(sessionId, "EMBED_QUERY", question, useCache, true);
            if (!hasBedrockDocs) {
                retrievalProviderUsed = mockQueryEmb.providerUsed();
                retrievalFallbackUsed = mockQueryEmb.fallbackUsed();
            }
            retrieved.addAll(retrievalService.retrieveTopK(sessionId, mockQueryEmb.vector(), AiGateway.PROVIDER_MOCK, topK));
        }

        retrieved.sort(Comparator.comparingDouble(ChunkRetrievalService.RetrievedChunk::similarity).reversed());
        if (retrieved.size() > topK) {
            retrieved = new ArrayList<>(retrieved.subList(0, topK));
        }

        double topSimilarity = retrieved.isEmpty() ? 0.0 : retrieved.get(0).similarity();
        double threshold = properties.getAi().getMinSimilarityThreshold();

        // 5. Refuse without calling the answer model if best match is below threshold
        if (retrieved.isEmpty() || topSimilarity < threshold) {
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
            if (useCache) {
                answerCacheService.save(sessionId, docVersion, questionHash,
                        PromptBuilder.REFUSAL_TEXT, List.of(), true, retrievalProviderUsed, retrievalFallbackUsed);
            }
            return new QuestionResponse(
                    PromptBuilder.REFUSAL_TEXT,
                    List.of(),
                    true,
                    false,
                    topSimilarity,
                    latencyMs,
                    retrievalProviderUsed,
                    retrievalFallbackUsed
            );
        }

        // 6. Build prompt-injection-resistant prompt capped by maxInputContextTokens
        PromptBuilder.BuiltPrompt built = promptBuilder.build(question, retrieved);
        AiGateway.AnswerOutcome answerOutcome = aiGateway.generateAnswer(sessionId, built.systemPrompt(), built.userPrompt());

        String answerText = answerOutcome.result().answerText();
        boolean modelRefused = answerText.isBlank()
                || answerText.toLowerCase(Locale.ROOT).contains("couldn't find this in your documents")
                || answerText.toLowerCase(Locale.ROOT).contains("could not find this in your documents");

        List<CitationDto> citations = new ArrayList<>();
        if (!modelRefused) {
            int idx = 1;
            for (ChunkRetrievalService.RetrievedChunk chunk : built.includedChunks()) {
                citations.add(new CitationDto(
                        idx++,
                        chunk.documentId(),
                        chunk.fileName(),
                        chunk.pageNumber(),
                        chunk.content(),
                        round4(chunk.similarity())
                ));
            }
        } else {
            answerText = PromptBuilder.REFUSAL_TEXT;
        }

        String providerUsed = answerOutcome.providerUsed();
        boolean fallbackUsed = answerOutcome.fallbackUsed();

        if (useCache) {
            answerCacheService.save(sessionId, docVersion, questionHash,
                    answerText, citations, modelRefused, providerUsed, fallbackUsed);
        }

        long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
        return new QuestionResponse(
                answerText,
                citations,
                modelRefused,
                false,
                round4(topSimilarity),
                latencyMs,
                providerUsed,
                fallbackUsed
        );
    }

    private double round4(double val) {
        return Math.round(val * 10_000.0) / 10_000.0;
    }
}
