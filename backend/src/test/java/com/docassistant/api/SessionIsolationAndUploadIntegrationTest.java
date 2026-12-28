package com.docassistant.api;

import com.docassistant.api.dto.DocumentResponse;
import com.docassistant.ratelimit.RateLimitService;
import com.docassistant.support.AbstractPostgresIntegrationTest;
import com.docassistant.support.TestPdfFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SessionIsolationAndUploadIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void resetDatabase() {
        jdbcTemplate.execute("DELETE FROM rate_limit_counters");
        jdbcTemplate.execute("DELETE FROM sessions");
    }

    @Test
    void enforcesCsrfSessionIsolationAndNonResettingUploadQuotas() throws Exception {
        // 1. Bootstrap Session A via GET /api/limits (receives HttpOnly sid + XSRF-TOKEN cookies)
        ResponseEntity<RateLimitService.LimitsSnapshot> limitsA = restTemplate.getForEntity(
                "/api/limits", RateLimitService.LimitsSnapshot.class);
        assertThat(limitsA.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(limitsA.getBody()).isNotNull();
        assertThat(limitsA.getBody().uploadsRemainingToday()).isEqualTo(10);

        List<String> cookiesA = limitsA.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookiesA).isNotNull();
        String sidA = extractCookieValue(cookiesA, "sid");
        String xsrfA = extractCookieValue(cookiesA, "XSRF-TOKEN");
        assertThat(sidA).isNotBlank();
        assertThat(xsrfA).isNotBlank();
        assertThat(limitsA.getHeaders().getFirst("X-XSRF-TOKEN")).isEqualTo(xsrfA);
        assertThat(cookiesA.stream().filter(c -> c.startsWith("sid=")).findFirst().orElse(""))
                .contains("HttpOnly");

        byte[] samplePdf = TestPdfFactory.createTextPdf(List.of("Quarterly financial overview and project milestones."));

        // 2. Upload WITHOUT CSRF token header must be rejected with 403
        ResponseEntity<String> missingCsrf = upload(samplePdf, "policy.pdf", sidA, xsrfA, null);
        assertThat(missingCsrf.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(missingCsrf.getBody()).contains("CSRF_INVALID");

        // 3. Upload WITH valid CSRF token succeeds (202 Accepted)
        ResponseEntity<DocumentResponse> uploaded = uploadTyped(samplePdf, "policy.pdf", sidA, xsrfA, xsrfA);
        assertThat(uploaded.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(uploaded.getBody()).isNotNull();
        assertThat(uploaded.getBody().fileName()).isEqualTo("policy.pdf");

        // 4. Bootstrap Session B and verify Session B cannot see or delete Session A's document
        ResponseEntity<String> limitsB = restTemplate.getForEntity("/api/limits", String.class);
        List<String> cookiesB = limitsB.getHeaders().get(HttpHeaders.SET_COOKIE);
        String sidB = extractCookieValue(cookiesB, "sid");
        String xsrfB = extractCookieValue(cookiesB, "XSRF-TOKEN");

        HttpHeaders headersB = cookieHeaders(sidB, xsrfB, xsrfB);
        ResponseEntity<DocumentResponse[]> docsB = restTemplate.exchange(
                "/api/documents", HttpMethod.GET, new HttpEntity<>(headersB), DocumentResponse[].class);
        assertThat(docsB.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(docsB.getBody()).isEmpty();

        ResponseEntity<String> deleteAttemptByB = restTemplate.exchange(
                "/api/documents/" + uploaded.getBody().id(),
                HttpMethod.DELETE,
                new HttpEntity<>(headersB),
                String.class
        );
        assertThat(deleteAttemptByB.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 5. Session A deletes its own document -> succeeds, but daily upload quota does NOT reset!
        HttpHeaders headersA = cookieHeaders(sidA, xsrfA, xsrfA);
        ResponseEntity<Void> deleteByA = restTemplate.exchange(
                "/api/documents/" + uploaded.getBody().id(),
                HttpMethod.DELETE,
                new HttpEntity<>(headersA),
                Void.class
        );
        assertThat(deleteByA.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<RateLimitService.LimitsSnapshot> limitsAfterDelete = restTemplate.exchange(
                "/api/limits", HttpMethod.GET, new HttpEntity<>(headersA), RateLimitService.LimitsSnapshot.class);
        assertThat(limitsAfterDelete.getBody()).isNotNull();
        assertThat(limitsAfterDelete.getBody().uploadsRemainingToday()).isEqualTo(9);
    }

    private ResponseEntity<String> upload(byte[] bytes, String filename, String sid, String xsrfCookie, String xsrfHeader) {
        return restTemplate.exchange(
                "/api/documents",
                HttpMethod.POST,
                multipartRequest(bytes, filename, sid, xsrfCookie, xsrfHeader),
                String.class
        );
    }

    private ResponseEntity<DocumentResponse> uploadTyped(byte[] bytes, String filename, String sid, String xsrfCookie, String xsrfHeader) {
        return restTemplate.exchange(
                "/api/documents",
                HttpMethod.POST,
                multipartRequest(bytes, filename, sid, xsrfCookie, xsrfHeader),
                DocumentResponse.class
        );
    }

    private HttpEntity<MultiValueMap<String, Object>> multipartRequest(
            byte[] bytes, String filename, String sid, String xsrfCookie, String xsrfHeader
    ) {
        HttpHeaders headers = cookieHeaders(sid, xsrfCookie, xsrfHeader);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);

        ByteArrayResource resource = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", resource);
        return new HttpEntity<>(body, headers);
    }

    private HttpHeaders cookieHeaders(String sid, String xsrfCookie, String xsrfHeader) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "sid=" + sid + "; XSRF-TOKEN=" + xsrfCookie);
        if (xsrfHeader != null) {
            headers.add("X-XSRF-TOKEN", xsrfHeader);
        }
        return headers;
    }

    private String extractCookieValue(List<String> setCookies, String name) {
        for (String header : setCookies) {
            if (header.startsWith(name + "=")) {
                int end = header.indexOf(';');
                return header.substring(name.length() + 1, end > 0 ? end : header.length());
            }
        }
        return "";
    }
}
