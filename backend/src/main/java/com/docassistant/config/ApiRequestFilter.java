package com.docassistant.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.web.filter.OncePerRequestFilter;

import com.docassistant.api.error.ApiError;
import com.docassistant.api.error.ApiException;
import com.docassistant.ratelimit.ClientIpResolver;
import com.docassistant.ratelimit.IpHasher;
import com.docassistant.ratelimit.RateLimitService;
import com.docassistant.session.SessionService;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Handles three cross-cutting concerns for /api/** endpoints:
 * 1. Resolves and hashes the client IP, enforcing the global 60 req/min/IP limit.
 * 2. Issues or loads the anonymous HttpOnly session cookie (24h TTL).
 * 3. Enforces double-submit CSRF tokens and Origin validation on state-changing requests.
 */
public class ApiRequestFilter extends OncePerRequestFilter {

    public static final String IP_HASH_ATTR = "docassistant.ipHash";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final AppProperties properties;
    private final ClientIpResolver clientIpResolver;
    private final IpHasher ipHasher;
    private final RateLimitService rateLimitService;
    private final SessionService sessionService;
    private final ObjectMapper objectMapper;

    public ApiRequestFilter(
            AppProperties properties,
            ClientIpResolver clientIpResolver,
            IpHasher ipHasher,
            RateLimitService rateLimitService,
            SessionService sessionService,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.clientIpResolver = clientIpResolver;
        this.ipHasher = ipHasher;
        this.rateLimitService = rateLimitService;
        this.sessionService = sessionService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (!uri.startsWith("/api/") || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        // Internal local evaluation harness (disabled by default; never consumes public quotas).
        if (uri.startsWith("/api/internal/eval/")) {
            if (!isValidEvalRequest(request)) {
                writeError(response, HttpStatus.FORBIDDEN, "EVAL_FORBIDDEN", "Local evaluation endpoint is disabled or unauthorized.", null);
                return;
            }
            filterChain.doFilter(request, response);
            return;
        }

        String clientIp = clientIpResolver.resolveClientIp(request);
        String ipHash = ipHasher.hashIp(clientIp);
        request.setAttribute(IP_HASH_ATTR, ipHash);

        // 1. General API rate limit (60/min per IP)
        try {
            rateLimitService.consumeGeneralApiRequest(ipHash);
        } catch (ApiException ex) {
            writeError(response, ex.getStatus(), ex.getCode(), ex.getMessage(), ex.getRetryAfterSeconds());
            return;
        }

        // 2. Anonymous session cookie (HttpOnly, SameSite, Secure in prod)
        String sidCookie = readCookie(request, properties.getSession().getCookieName());
        SessionService.SessionResolution resolution = sessionService.resolveOrCreate(sidCookie);
        request.setAttribute(SessionService.SESSION_ID_ATTR, resolution.session().getId());

        if (resolution.newlyCreated()) {
            response.addHeader(
                    HttpHeaders.SET_COOKIE,
                    sessionCookie(
                            properties.getSession().getCookieName(),
                            resolution.session().getId().toString(),
                            true
                    ).toString()
            );
        }

        // 3. CSRF double-submit cookie + Origin check.
        // The SPA on another origin cannot read this cookie via document.cookie, so the
        // token is also returned in X-XSRF-TOKEN for the frontend to echo on mutations.
        String csrfCookieName = properties.getSession().getCsrfCookieName();
        String csrfHeaderName = properties.getSession().getCsrfHeaderName();
        String csrfToken = readCookie(request, csrfCookieName);
        if (csrfToken == null || csrfToken.isBlank()) {
            csrfToken = generateCsrfToken();
            response.addHeader(HttpHeaders.SET_COOKIE, sessionCookie(csrfCookieName, csrfToken, false).toString());
        }
        response.setHeader(csrfHeaderName, csrfToken);

        if (properties.getSecurity().isCsrfEnabled() && !SAFE_METHODS.contains(request.getMethod().toUpperCase())) {
            String origin = request.getHeader(HttpHeaders.ORIGIN);
            if (origin != null && !origin.isBlank() && !origin.equals(properties.getSecurity().getFrontendOrigin())) {
                writeError(response, HttpStatus.FORBIDDEN, "ORIGIN_NOT_ALLOWED", "Request origin is not permitted.", null);
                return;
            }

            String headerToken = request.getHeader(csrfHeaderName);
            if (headerToken == null || !constantTimeEquals(csrfToken, headerToken)) {
                writeError(response, HttpStatus.FORBIDDEN, "CSRF_INVALID",
                        "Missing or invalid CSRF token. Refresh the page and try again.", null);
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private boolean isValidEvalRequest(HttpServletRequest request) {
        if (!properties.getEval().isEnabled()) {
            return false;
        }
        String supplied = request.getHeader("X-Eval-Secret");
        String expected = properties.getEval().getSecret();
        return supplied != null && expected != null && !expected.isBlank() && constantTimeEquals(expected, supplied);
    }

    private ResponseCookie sessionCookie(String name, String value, boolean httpOnly) {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from(name, value)
                .httpOnly(httpOnly)
                .secure(properties.getSession().isCookieSecure())
                .sameSite(properties.getSession().getCookieSameSite())
                .path("/")
                .maxAge(Duration.ofHours(properties.getSession().getTtlHours()));
        if (shouldPartitionCrossSiteCookies()) {
            builder.partitioned(true);
        }
        return builder.build();
    }

    private boolean shouldPartitionCrossSiteCookies() {
        return properties.getSession().isCookieSecure()
                && "None".equalsIgnoreCase(properties.getSession().getCookieSameSite());
    }

    private String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private String generateCsrfToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
        );
    }

    private void writeError(
            HttpServletResponse response,
            HttpStatus status,
            String code,
            String message,
            Long retryAfterSeconds
    ) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        }
        objectMapper.writeValue(response.getWriter(), ApiError.of(code, message));
    }
}
