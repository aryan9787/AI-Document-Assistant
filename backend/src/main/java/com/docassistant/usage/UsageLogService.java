package com.docassistant.usage;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.UUID;

@Service
public class UsageLogService {

    private static final String INSERT_SQL = """
            INSERT INTO usage_logs
                (session_id, operation, provider, model_id, input_tokens, output_tokens, estimated_cost_usd, cache_hit, latency_ms, created_at)
            VALUES
                (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
            """;

    private final JdbcTemplate jdbcTemplate;

    public UsageLogService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void record(
            UUID sessionId,
            String operation,
            String provider,
            String modelId,
            int inputTokens,
            int outputTokens,
            BigDecimal estimatedCostUsd,
            boolean cacheHit,
            int latencyMs
    ) {
        jdbcTemplate.update(
                INSERT_SQL,
                sessionId,
                operation,
                provider,
                modelId,
                inputTokens,
                outputTokens,
                estimatedCostUsd,
                cacheHit,
                latencyMs
        );
    }
}
