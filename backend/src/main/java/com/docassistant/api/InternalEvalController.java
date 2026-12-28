package com.docassistant.api;

import com.docassistant.api.dto.DocumentResponse;
import com.docassistant.api.dto.QuestionResponse;
import com.docassistant.document.DocumentEntity;
import com.docassistant.document.DocumentIngestionService;
import com.docassistant.document.DocumentService;
import com.docassistant.qa.QuestionAnsweringService;
import com.docassistant.session.SessionRepository;
import com.docassistant.session.SessionService;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Local-only evaluation harness endpoint (disabled by default via app.eval.enabled=false and
 * protected by X-Eval-Secret). Allows the evaluation script to run without consuming public quotas.
 */
@Hidden
@RestController
@RequestMapping("/api/internal/eval")
public class InternalEvalController {

    private final SessionService sessionService;
    private final SessionRepository sessionRepository;
    private final DocumentService documentService;
    private final DocumentIngestionService ingestionService;
    private final QuestionAnsweringService qaService;
    private final JdbcTemplate jdbcTemplate;

    public InternalEvalController(
            SessionService sessionService,
            SessionRepository sessionRepository,
            DocumentService documentService,
            DocumentIngestionService ingestionService,
            QuestionAnsweringService qaService,
            JdbcTemplate jdbcTemplate
    ) {
        this.sessionService = sessionService;
        this.sessionRepository = sessionRepository;
        this.documentService = documentService;
        this.ingestionService = ingestionService;
        this.qaService = qaService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @PostMapping("/sessions")
    public Map<String, Object> createEvalSession() {
        UUID id = sessionService.resolveOrCreate(null).session().getId();
        return Map.of("sessionId", id);
    }

    @PostMapping(value = "/sessions/{sessionId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public DocumentResponse uploadAndIngest(
            @PathVariable("sessionId") UUID sessionId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(name = "useCache", defaultValue = "true") boolean useCache
    ) throws IOException {
        DocumentEntity doc = documentService.uploadForEvaluation(sessionId, file);
        ingestionService.ingestDocument(doc.getId(), useCache);
        return DocumentResponse.from(documentService.listDocuments(sessionId).stream()
                .filter(d -> d.getId().equals(doc.getId()))
                .findFirst()
                .orElse(doc));
    }

    @PostMapping("/sessions/{sessionId}/questions")
    public QuestionResponse askEvalQuestion(
            @PathVariable("sessionId") UUID sessionId,
            @RequestBody EvalQuestionBody body
    ) {
        boolean useCache = body.useCache() == null || body.useCache();
        return qaService.askForEvaluation(sessionId, body.question(), useCache);
    }

    @GetMapping("/sessions/{sessionId}/usage")
    public EvalUsageSummary getSessionUsage(@PathVariable("sessionId") UUID sessionId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT
                    COUNT(*) FILTER (WHERE cache_hit = false) AS api_calls,
                    COUNT(*) FILTER (WHERE cache_hit = false AND operation LIKE 'EMBED%') AS embed_calls,
                    COUNT(*) FILTER (WHERE cache_hit = false AND operation = 'ANSWER') AS answer_calls,
                    COUNT(*) FILTER (WHERE cache_hit = true) AS cache_hits,
                    COALESCE(SUM(input_tokens), 0) AS total_input_tokens,
                    COALESCE(SUM(output_tokens), 0) AS total_output_tokens,
                    COALESCE(SUM(estimated_cost_usd), 0) AS total_cost_usd
                FROM usage_logs
                WHERE session_id = ?
                """,
                (rs, rowNum) -> new EvalUsageSummary(
                        rs.getInt("api_calls"),
                        rs.getInt("embed_calls"),
                        rs.getInt("answer_calls"),
                        rs.getInt("cache_hits"),
                        rs.getInt("total_input_tokens"),
                        rs.getInt("total_output_tokens"),
                        rs.getBigDecimal("total_cost_usd")
                ),
                sessionId
        );
    }

    @DeleteMapping("/sessions/{sessionId}")
    public void deleteEvalSession(@PathVariable("sessionId") UUID sessionId) {
        sessionRepository.deleteById(sessionId);
    }

    public record EvalQuestionBody(String question, Boolean useCache) {
    }

    public record EvalUsageSummary(
            int apiCalls,
            int embedCalls,
            int answerCalls,
            int cacheHits,
            int totalInputTokens,
            int totalOutputTokens,
            BigDecimal totalCostUsd
    ) {
    }
}
