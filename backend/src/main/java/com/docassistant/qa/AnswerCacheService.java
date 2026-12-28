package com.docassistant.qa;

import com.docassistant.api.dto.CitationDto;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class AnswerCacheService {

    private static final String SELECT_SQL = """
            SELECT answer_text, citations_json::text, refused, ai_provider, fallback_used
            FROM answer_cache
            WHERE session_id = ? AND doc_version = ? AND question_hash = ?
            """;

    private static final String UPSERT_SQL = """
            INSERT INTO answer_cache
                (session_id, doc_version, question_hash, answer_text, citations_json, refused, ai_provider, fallback_used, created_at)
            VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, NOW())
            ON CONFLICT (session_id, doc_version, question_hash) DO NOTHING
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public AnswerCacheService(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public Optional<CachedAnswer> find(UUID sessionId, long docVersion, String questionHash) {
        List<CachedAnswer> rows = jdbcTemplate.query(
                SELECT_SQL,
                (rs, rowNum) -> {
                    String answer = rs.getString("answer_text");
                    String json = rs.getString(2);
                    boolean refused = rs.getBoolean("refused");
                    String aiProvider = rs.getString("ai_provider");
                    boolean fallbackUsed = rs.getBoolean("fallback_used");
                    return new CachedAnswer(answer, deserializeCitations(json), refused, aiProvider, fallbackUsed);
                },
                sessionId,
                docVersion,
                questionHash
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public void save(
            UUID sessionId,
            long docVersion,
            String questionHash,
            String answerText,
            List<CitationDto> citations,
            boolean refused,
            String aiProvider,
            boolean fallbackUsed
    ) {
        String json = serializeCitations(citations);
        jdbcTemplate.update(UPSERT_SQL, sessionId, docVersion, questionHash, answerText, json, refused, aiProvider, fallbackUsed);
    }

    private String serializeCitations(List<CitationDto> citations) {
        try {
            return objectMapper.writeValueAsString(citations);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize citations", ex);
        }
    }

    private List<CitationDto> deserializeCitations(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to deserialize citations", ex);
        }
    }

    public record CachedAnswer(
            String answerText,
            List<CitationDto> citations,
            boolean refused,
            String aiProvider,
            boolean fallbackUsed
    ) {
    }
}
