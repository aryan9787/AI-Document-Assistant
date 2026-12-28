package com.docassistant.document;

import com.docassistant.ai.AiGateway;
import com.docassistant.api.error.ApiException;
import com.docassistant.config.AppProperties;
import com.docassistant.queue.JobEntity;
import com.docassistant.queue.JobQueueService;
import com.docassistant.queue.WorkerEntity;
import com.docassistant.queue.WorkerService;
import com.docassistant.session.SessionService;
import com.docassistant.support.AbstractPostgresIntegrationTest;
import com.docassistant.support.TestPdfFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IngestionIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private SessionService sessionService;

    @Autowired
    private DocumentService documentService;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentBlobRepository documentBlobRepository;

    @Autowired
    private DocumentIngestionJobHandler ingestionJobHandler;

    @Autowired
    private DocumentIngestionService ingestionService;

    @Autowired
    private JobQueueService jobQueueService;

    @Autowired
    private WorkerService workerService;

    @Autowired
    private AiGateway aiGateway;

    @Autowired
    private AppProperties properties;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void resetTables() {
        jdbcTemplate.execute("DELETE FROM usage_logs");
        jdbcTemplate.execute("DELETE FROM dead_letter_jobs");
        jdbcTemplate.execute("DELETE FROM jobs");
        jdbcTemplate.execute("DELETE FROM workers");
        jdbcTemplate.execute("DELETE FROM rate_limit_counters");
        jdbcTemplate.execute("DELETE FROM sessions");
    }

    @Test
    void ingestsMultiPagePdfIdempotentlyDeletesTempBlobAndUsesEmbeddingCacheOnRetry() throws Exception {
        UUID sessionId = sessionService.resolveOrCreate(null).session().getId();
        byte[] pdfBytes = TestPdfFactory.createTextPdf(List.of(
                "Page one describes refund eligibility within 30 calendar days of invoice date.",
                "Page two explains support office hours from Monday to Friday 9 AM to 5 PM UTC."
        ));
        MockMultipartFile file = new MockMultipartFile("file", "handbook.pdf", "application/pdf", pdfBytes);

        DocumentEntity uploaded = documentService.uploadDocument(sessionId, "test-ip-hash", file);
        assertThat(uploaded.getStatus()).isEqualTo(DocumentStatus.QUEUED);
        assertThat(documentBlobRepository.existsById(uploaded.getId())).isTrue();

        WorkerEntity worker = workerService.registerWorker("ingest-test-worker");
        JobEntity job = jobQueueService.claimNextJob(worker.getId()).orElseThrow();
        ingestionJobHandler.execute(job);
        jobQueueService.completeJob(job.getId(), worker.getId());

        DocumentEntity ready = documentRepository.findById(uploaded.getId()).orElseThrow();
        assertThat(ready.getStatus()).isEqualTo(DocumentStatus.READY);
        assertThat(ready.getAiProvider()).isEqualTo("MOCK");
        assertThat(documentBlobRepository.existsById(uploaded.getId())).isFalse();

        Integer chunkCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM document_chunks WHERE document_id = ?",
                Integer.class,
                uploaded.getId()
        );
        assertThat(chunkCount).isEqualTo(2);

        List<Integer> pages = jdbcTemplate.queryForList(
                "SELECT page_number FROM document_chunks WHERE document_id = ? ORDER BY chunk_index",
                Integer.class,
                uploaded.getId()
        );
        assertThat(pages).containsExactly(1, 2);

        // Simulate an idempotent retry: re-store blob and re-ingest -> chunk count stays 2 and cache hits occur!
        documentBlobRepository.save(new DocumentBlobEntity(uploaded.getId(), pdfBytes, Instant.now()));
        ingestionService.ingestDocument(uploaded.getId());

        Integer chunkCountAfterRetry = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM document_chunks WHERE document_id = ?",
                Integer.class,
                uploaded.getId()
        );
        assertThat(chunkCountAfterRetry).isEqualTo(2);

        Integer cacheHitLogs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM usage_logs WHERE session_id = ? AND cache_hit = true",
                Integer.class,
                sessionId
        );
        assertThat(cacheHitLogs).isEqualTo(2);
    }

    @Test
    void bedrockKillSwitchImmediatelyBlocksCalls() {
        String originalProvider = properties.getAi().getProvider();
        boolean originalEnabled = properties.getAi().isBedrockEnabled();
        try {
            properties.getAi().setProvider("bedrock");
            properties.getAi().setBedrockEnabled(false);

            assertThatThrownBy(() -> aiGateway.embed(null, "EMBED_QUERY", "hello world"))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> {
                        ApiException api = (ApiException) ex;
                        assertThat(api.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                        assertThat(api.getCode()).isEqualTo("BEDROCK_DISABLED");
                    });
        } finally {
            properties.getAi().setProvider(originalProvider);
            properties.getAi().setBedrockEnabled(originalEnabled);
            aiGateway.resetFallbackCooldown();
        }
    }

    @Test
    void autoModeFallsBackToMockWhenBedrockIsUnavailable() {
        String originalProvider = properties.getAi().getProvider();
        boolean originalEnabled = properties.getAi().isBedrockEnabled();
        try {
            aiGateway.resetFallbackCooldown();
            properties.getAi().setProvider("auto");
            properties.getAi().setBedrockEnabled(true);

            // Without valid/accessible Bedrock access in test environment, auto mode falls back cleanly to MOCK
            AiGateway.EmbedOutcome outcome = aiGateway.embed(null, "EMBED_QUERY", "fallback verification text");
            assertThat(outcome.providerUsed()).isEqualTo(AiGateway.PROVIDER_MOCK);
            assertThat(outcome.fallbackUsed()).isTrue();
            assertThat(outcome.result().vector()).hasSize(1024);
        } finally {
            properties.getAi().setProvider(originalProvider);
            properties.getAi().setBedrockEnabled(originalEnabled);
            aiGateway.resetFallbackCooldown();
        }
    }
}
