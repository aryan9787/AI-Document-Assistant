package com.docassistant.document;

import com.docassistant.ai.AiGateway;
import com.docassistant.usage.UsageLogService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * Caches embeddings by (session_id, content_sha256, model_id) so duplicate chunks,
 * retries, or repeated questions inside a session never pay for duplicate Bedrock embedding calls.
 */
@Service
public class EmbeddingCacheService {

    private static final String SELECT_SQL = """
            SELECT embedding::text, token_count
            FROM embedding_cache
            WHERE session_id = ? AND content_sha256 = ? AND model_id = ?
            """;

    private static final String UPSERT_SQL = """
            INSERT INTO embedding_cache (session_id, content_sha256, model_id, embedding, token_count, created_at)
            VALUES (?, ?, ?, CAST(? AS vector), ?, NOW())
            ON CONFLICT (session_id, content_sha256, model_id) DO NOTHING
            """;

    private final JdbcTemplate jdbcTemplate;
    private final AiGateway aiGateway;
    private final UsageLogService usageLogService;

    public EmbeddingCacheService(
            JdbcTemplate jdbcTemplate,
            AiGateway aiGateway,
            UsageLogService usageLogService
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.aiGateway = aiGateway;
        this.usageLogService = usageLogService;
    }

    public CachedEmbedding getOrCompute(UUID sessionId, String operation, String text) {
        return getOrCompute(sessionId, operation, text, true, false);
    }

    public CachedEmbedding getOrCompute(UUID sessionId, String operation, String text, boolean useCache) {
        return getOrCompute(sessionId, operation, text, useCache, false);
    }

    public CachedEmbedding getOrCompute(
            UUID sessionId,
            String operation,
            String text,
            boolean useCache,
            boolean forceMock
    ) {
        String contentHash = PdfValidator.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
        String expectedProvider = forceMock ? AiGateway.PROVIDER_MOCK : aiGateway.activeProviderName();
        String expectedModelId = aiGateway.embeddingModelIdForProvider(expectedProvider);

        if (useCache) {
            CachedEmbedding hit = lookupCache(sessionId, operation, contentHash, expectedProvider, expectedModelId);
            if (hit != null) {
                return hit;
            }
        }

        AiGateway.EmbedOutcome outcome = forceMock
                ? aiGateway.embedWithMock(sessionId, operation, text, aiGateway.isAutoMode())
                : aiGateway.embed(sessionId, operation, text);

        if (useCache) {
            jdbcTemplate.update(
                    UPSERT_SQL,
                    sessionId,
                    contentHash,
                    outcome.result().modelId(),
                    VectorCodec.toPgVectorLiteral(outcome.result().vector()),
                    outcome.result().inputTokens()
            );
        }
        return new CachedEmbedding(
                outcome.result().vector(),
                outcome.result().inputTokens(),
                contentHash,
                false,
                outcome.providerUsed(),
                outcome.fallbackUsed()
        );
    }

    private CachedEmbedding lookupCache(
            UUID sessionId,
            String operation,
            String contentHash,
            String providerName,
            String modelId
    ) {
        List<CachedEmbedding> cached = jdbcTemplate.query(
                SELECT_SQL,
                (rs, rowNum) -> new CachedEmbedding(
                        VectorCodec.fromPgVectorLiteral(rs.getString(1)),
                        rs.getInt(2),
                        contentHash,
                        true,
                        providerName,
                        false
                ),
                sessionId,
                contentHash,
                modelId
        );
        if (!cached.isEmpty()) {
            usageLogService.record(sessionId, operation, providerName, modelId,
                    0, 0, BigDecimal.ZERO, true, 0);
            return cached.get(0);
        }
        return null;
    }

    public record CachedEmbedding(
            float[] vector,
            int tokenCount,
            String contentSha256,
            boolean cacheHit,
            String providerUsed,
            boolean fallbackUsed
    ) {
    }
}
