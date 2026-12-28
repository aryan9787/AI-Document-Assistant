package com.docassistant.ratelimit;

import com.docassistant.api.error.ApiException;
import com.docassistant.config.AppProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Atomic PostgreSQL-backed rate limiter.
 * Enforces both per-IP (salted hash) and application-wide limits across restarts and concurrent requests.
 */
@Service
public class RateLimitService {

    public static final String GLOBAL_SUBJECT = "GLOBAL";

    private static final String ATOMIC_INCREMENT_SQL = """
            INSERT INTO rate_limit_counters (scope, subject_key, window_start, count, updated_at)
            SELECT ?, ?, ?, ?, NOW()
            WHERE ? <= ?
            ON CONFLICT (scope, subject_key, window_start)
            DO UPDATE SET
                count = rate_limit_counters.count + EXCLUDED.count,
                updated_at = NOW()
            WHERE rate_limit_counters.count + EXCLUDED.count <= ?
            RETURNING count
            """;

    private static final String CURRENT_COUNT_SQL = """
            SELECT count FROM rate_limit_counters
            WHERE scope = ? AND subject_key = ? AND window_start = ?
            """;

    private final JdbcTemplate jdbcTemplate;
    private final AppProperties properties;
    private final Clock clock;

    @Autowired
    public RateLimitService(JdbcTemplate jdbcTemplate, AppProperties properties) {
        this(jdbcTemplate, properties, Clock.systemUTC());
    }

    RateLimitService(JdbcTemplate jdbcTemplate, AppProperties properties, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public void consumeGeneralApiRequest(String ipHash) {
        consumeOrThrow(
                RateLimitScope.ALL_API_IP_MINUTE,
                ipHash,
                1,
                properties.getRatelimit().getAllApiPerIpPerMinute()
        );
    }

    @Transactional
    public void consumeUploadQuota(String ipHash, int pageCount) {
        AppProperties.Ratelimit rl = properties.getRatelimit();
        consumeOrThrow(RateLimitScope.UPLOADS_IP_DAY, ipHash, 1, rl.getUploadsPerIpPerDay());
        consumeOrThrow(RateLimitScope.UPLOADS_GLOBAL_DAY, GLOBAL_SUBJECT, 1, rl.getUploadsGlobalPerDay());
        consumeOrThrow(RateLimitScope.PAGES_GLOBAL_DAY, GLOBAL_SUBJECT, pageCount, rl.getPagesGlobalPerDay());
    }

    @Transactional
    public void consumeQuestionQuota(String ipHash) {
        AppProperties.Ratelimit rl = properties.getRatelimit();
        consumeOrThrow(RateLimitScope.QUESTIONS_IP_MINUTE, ipHash, 1, rl.getQuestionsPerIpPerMinute());
        consumeOrThrow(RateLimitScope.QUESTIONS_IP_DAY, ipHash, 1, rl.getQuestionsPerIpPerDay());
        consumeOrThrow(RateLimitScope.QUESTIONS_GLOBAL_DAY, GLOBAL_SUBJECT, 1, rl.getQuestionsGlobalPerDay());
    }

    @Transactional(readOnly = true)
    public LimitsSnapshot getSnapshot(String ipHash) {
        AppProperties.Ratelimit rl = properties.getRatelimit();
        Instant now = clock.instant();
        Instant minuteWindow = truncateToWindow(now, ChronoUnit.MINUTES);
        Instant dayWindow = truncateToWindow(now, ChronoUnit.DAYS);

        int apiIpMinUsed = currentCount(RateLimitScope.ALL_API_IP_MINUTE, ipHash, minuteWindow);
        int qIpMinUsed = currentCount(RateLimitScope.QUESTIONS_IP_MINUTE, ipHash, minuteWindow);
        int qIpDayUsed = currentCount(RateLimitScope.QUESTIONS_IP_DAY, ipHash, dayWindow);
        int uIpDayUsed = currentCount(RateLimitScope.UPLOADS_IP_DAY, ipHash, dayWindow);
        int qGlobalDayUsed = currentCount(RateLimitScope.QUESTIONS_GLOBAL_DAY, GLOBAL_SUBJECT, dayWindow);
        int uGlobalDayUsed = currentCount(RateLimitScope.UPLOADS_GLOBAL_DAY, GLOBAL_SUBJECT, dayWindow);
        int pGlobalDayUsed = currentCount(RateLimitScope.PAGES_GLOBAL_DAY, GLOBAL_SUBJECT, dayWindow);

        int remainingQuestionsPerMinute = Math.max(0, rl.getQuestionsPerIpPerMinute() - qIpMinUsed);
        int remainingQuestionsToday = Math.max(0, Math.min(
                rl.getQuestionsPerIpPerDay() - qIpDayUsed,
                rl.getQuestionsGlobalPerDay() - qGlobalDayUsed
        ));
        int remainingUploadsToday = Math.max(0, Math.min(
                rl.getUploadsPerIpPerDay() - uIpDayUsed,
                rl.getUploadsGlobalPerDay() - uGlobalDayUsed
        ));
        int remainingPagesToday = Math.max(0, rl.getPagesGlobalPerDay() - pGlobalDayUsed);

        return new LimitsSnapshot(
                remainingQuestionsPerMinute,
                rl.getQuestionsPerIpPerMinute(),
                remainingQuestionsToday,
                rl.getQuestionsPerIpPerDay(),
                remainingUploadsToday,
                rl.getUploadsPerIpPerDay(),
                Math.max(0, rl.getQuestionsGlobalPerDay() - qGlobalDayUsed),
                rl.getQuestionsGlobalPerDay(),
                Math.max(0, rl.getUploadsGlobalPerDay() - uGlobalDayUsed),
                rl.getUploadsGlobalPerDay(),
                remainingPagesToday,
                rl.getPagesGlobalPerDay(),
                Math.max(0, rl.getAllApiPerIpPerMinute() - apiIpMinUsed),
                rl.getAllApiPerIpPerMinute(),
                minuteWindow.plus(1, ChronoUnit.MINUTES),
                dayWindow.plus(1, ChronoUnit.DAYS)
        );
    }

    private void consumeOrThrow(RateLimitScope scope, String subjectKey, int delta, int limit) {
        Instant now = clock.instant();
        Instant windowStart = truncateToWindow(now, scope.getWindowUnit());

        List<Integer> returned = jdbcTemplate.query(
                ATOMIC_INCREMENT_SQL,
                (rs, rowNum) -> rs.getInt(1),
                scope.name(),
                subjectKey,
                Timestamp.from(windowStart),
                delta,
                delta,
                limit,
                limit
        );

        if (returned.isEmpty()) {
            Instant resetAt = windowStart.plus(1, scope.getWindowUnit());
            long retryAfterSeconds = Math.max(1L, Duration.between(now, resetAt).getSeconds());
            String message = String.format(
                    "Rate limit reached for %s (limit: %d). Please try again after %s.",
                    scope.getDescription(),
                    limit,
                    resetAt
            );
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT_EXCEEDED", message, retryAfterSeconds);
        }
    }

    private int currentCount(RateLimitScope scope, String subjectKey, Instant windowStart) {
        List<Integer> rows = jdbcTemplate.query(
                CURRENT_COUNT_SQL,
                (rs, rowNum) -> rs.getInt(1),
                scope.name(),
                subjectKey,
                Timestamp.from(windowStart)
        );
        return rows.isEmpty() ? 0 : rows.get(0);
    }

    public static Instant truncateToWindow(Instant instant, ChronoUnit unit) {
        ZonedDateTime utc = instant.atZone(ZoneOffset.UTC);
        if (unit == ChronoUnit.DAYS) {
            return utc.truncatedTo(ChronoUnit.DAYS).toInstant();
        }
        return utc.truncatedTo(ChronoUnit.MINUTES).toInstant();
    }

    public record LimitsSnapshot(
            int questionsRemainingThisMinute,
            int questionsLimitPerMinute,
            int questionsRemainingToday,
            int questionsLimitPerDay,
            int uploadsRemainingToday,
            int uploadsLimitPerDay,
            int appQuestionsRemainingToday,
            int appQuestionsLimitPerDay,
            int appUploadsRemainingToday,
            int appUploadsLimitPerDay,
            int appPagesRemainingToday,
            int appPagesLimitPerDay,
            int apiRequestsRemainingThisMinute,
            int apiRequestsLimitPerMinute,
            Instant minuteResetAtUtc,
            Instant dailyResetAtUtc
    ) {
    }
}
