package com.docassistant.qa;

import com.docassistant.api.dto.QuestionResponse;
import com.docassistant.document.DocumentEntity;
import com.docassistant.document.DocumentIngestionService;
import com.docassistant.document.DocumentService;
import com.docassistant.session.SessionService;
import com.docassistant.support.AbstractPostgresIntegrationTest;
import com.docassistant.support.TestPdfFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class QuestionAnsweringIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private SessionService sessionService;

    @Autowired
    private DocumentService documentService;

    @Autowired
    private DocumentIngestionService ingestionService;

    @Autowired
    private QuestionAnsweringService qaService;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void resetAll() {
        jdbcTemplate.execute("DELETE FROM usage_logs");
        jdbcTemplate.execute("DELETE FROM rate_limit_counters");
        jdbcTemplate.execute("DELETE FROM sessions");
    }

    @Test
    void answersWithPageCitationsRefusesUnanswerableAndCachesByDocVersion() throws Exception {
        UUID sessionId = sessionService.resolveOrCreate(null).session().getId();
        byte[] pdf = TestPdfFactory.createTextPdf(List.of(
                "Employee travel policy: meal reimbursement cap is 75 USD per day during business travel.",
                "Annual leave entitlement is 20 paid vacation days per calendar year for full-time staff."
        ));
        DocumentEntity doc = documentService.uploadDocument(
                sessionId, "qa-ip-1",
                new MockMultipartFile("file", "hr-policy.pdf", "application/pdf", pdf)
        );
        ingestionService.ingestDocument(doc.getId());

        // 1. Answerable question -> returns grounded answer with page 1 citation
        QuestionResponse ans1 = qaService.ask(sessionId, "qa-ip-1", "What is the meal reimbursement cap during travel?");
        assertThat(ans1.refused()).isFalse();
        assertThat(ans1.cacheHit()).isFalse();
        assertThat(ans1.answer()).contains("75 USD");
        assertThat(ans1.citations()).isNotEmpty();
        assertThat(ans1.citations().get(0).fileName()).isEqualTo("hr-policy.pdf");
        assertThat(ans1.citations().get(0).pageNumber()).isEqualTo(1);

        // 2. Identical question -> served from answer_cache without calling answer model
        QuestionResponse ansCached = qaService.ask(sessionId, "qa-ip-1", "  What is the meal reimbursement cap during travel? ");
        assertThat(ansCached.cacheHit()).isTrue();
        assertThat(ansCached.answer()).isEqualTo(ans1.answer());

        // 3. Unanswerable question -> refused WITHOUT calling answer model
        Integer answerCallsBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM usage_logs WHERE session_id = ? AND operation = 'ANSWER' AND cache_hit = false",
                Integer.class,
                sessionId
        );
        QuestionResponse refused = qaService.ask(sessionId, "qa-ip-1", "What is the planetary atmosphere of Neptune?");
        assertThat(refused.refused()).isTrue();
        assertThat(refused.answer()).isEqualTo(PromptBuilder.REFUSAL_TEXT);
        assertThat(refused.citations()).isEmpty();

        Integer answerCallsAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM usage_logs WHERE session_id = ? AND operation = 'ANSWER' AND cache_hit = false",
                Integer.class,
                sessionId
        );
        assertThat(answerCallsAfter).isEqualTo(answerCallsBefore);
    }

    @Test
    void enforcesSessionIsolationAnd500CharacterQuestionLimit() throws Exception {
        // Upload doc into Session A
        UUID sessionA = sessionService.resolveOrCreate(null).session().getId();
        byte[] pdfA = TestPdfFactory.createTextPdf(List.of("Confidential Project Atlas launch code is ORION-99."));
        DocumentEntity docA = documentService.uploadDocument(
                sessionA, "qa-ip-a",
                new MockMultipartFile("file", "atlas.pdf", "application/pdf", pdfA)
        );
        ingestionService.ingestDocument(docA.getId());

        // Upload unrelated doc into Session B
        UUID sessionB = sessionService.resolveOrCreate(null).session().getId();
        byte[] pdfB = TestPdfFactory.createTextPdf(List.of("Cafeteria menu serves vegetable pasta every Tuesday."));
        DocumentEntity docB = documentService.uploadDocument(
                sessionB, "qa-ip-b",
                new MockMultipartFile("file", "menu.pdf", "application/pdf", pdfB)
        );
        ingestionService.ingestDocument(docB.getId());

        // Session B asks about Session A's secret -> MUST NOT retrieve Session A's chunk!
        QuestionResponse bResp = qaService.ask(sessionB, "qa-ip-b", "What is the Confidential Project Atlas launch code?");
        assertThat(bResp.refused()).isTrue();
        assertThat(bResp.answer()).doesNotContain("ORION-99");

        // HTTP validation: > 500 chars returns 400 VALIDATION_ERROR
        ResponseEntity<String> bootstrap = restTemplate.getForEntity("/api/limits", String.class);
        List<String> cookies = bootstrap.getHeaders().get(HttpHeaders.SET_COOKIE);
        String sid = extractCookie(cookies, "sid");
        String xsrf = extractCookie(cookies, "XSRF-TOKEN");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, "sid=" + sid + "; XSRF-TOKEN=" + xsrf);
        headers.add("X-XSRF-TOKEN", xsrf);

        String overLimitQuestion = "a".repeat(501);
        ResponseEntity<String> tooLongResp = restTemplate.exchange(
                "/api/questions",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("question", overLimitQuestion), headers),
                String.class
        );
        assertThat(tooLongResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(tooLongResp.getBody()).contains("VALIDATION_ERROR");
    }

    private String extractCookie(List<String> setCookies, String name) {
        for (String h : setCookies) {
            if (h.startsWith(name + "=")) {
                int end = h.indexOf(';');
                return h.substring(name.length() + 1, end > 0 ? end : h.length());
            }
        }
        return "";
    }
}
