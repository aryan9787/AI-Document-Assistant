package com.docassistant.ratelimit;

import com.docassistant.api.error.ApiException;
import com.docassistant.config.AppProperties;
import com.docassistant.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitConcurrencyIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired
    private IpHasher ipHasher;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanCounters() {
        jdbcTemplate.execute("DELETE FROM rate_limit_counters");
    }

    @Test
    void enforcesPerMinuteQuestionLimitAtomicallyUnderConcurrency() throws Exception {
        String ipHash = ipHasher.hashIp("203.0.113.42");
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger rejected429 = new AtomicInteger();

        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                ready.countDown();
                go.await();
                try {
                    rateLimitService.consumeQuestionQuota(ipHash);
                    succeeded.incrementAndGet();
                } catch (ApiException ex) {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getRetryAfterSeconds()).isPositive();
                    rejected429.incrementAndGet();
                }
                return null;
            });
        }

        List<Future<Void>> futures = new ArrayList<>();
        for (Callable<Void> task : tasks) {
            futures.add(pool.submit(task));
        }
        ready.await();
        go.countDown();
        for (Future<Void> f : futures) {
            f.get();
        }
        pool.shutdown();

        assertThat(succeeded.get()).isEqualTo(7);
        assertThat(rejected429.get()).isEqualTo(13);
    }

    @Test
    void uploadQuotaRollsBackWhenGlobalPageLimitIsExceeded() {
        String ipHash1 = ipHasher.hashIp("198.51.100.1");
        String ipHash2 = ipHasher.hashIp("198.51.100.2");

        // Consume 290 of 300 global daily pages across two different IPs.
        rateLimitService.consumeUploadQuota(ipHash1, 150);
        rateLimitService.consumeUploadQuota(ipHash1, 140);

        // Next upload needs 20 pages -> exceeds 300 global page limit -> must roll back ipHash2's upload count too!
        try {
            rateLimitService.consumeUploadQuota(ipHash2, 20);
        } catch (ApiException ex) {
            assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        }

        RateLimitService.LimitsSnapshot snapshot = rateLimitService.getSnapshot(ipHash2);
        assertThat(snapshot.uploadsRemainingToday()).isEqualTo(10);
        assertThat(snapshot.appPagesRemainingToday()).isEqualTo(10);
    }

    @Test
    void ignoresSpoofedForwardedHeaderWhenProxyIsUntrusted() {
        AppProperties props = new AppProperties();
        props.getSecurity().setTrustedProxies("10.0.0.0/8");
        ClientIpResolver resolver = new ClientIpResolver(props);

        MockHttpServletRequest untrusted = new MockHttpServletRequest();
        untrusted.setRemoteAddr("198.51.100.77");
        untrusted.addHeader("X-Forwarded-For", "1.2.3.4");
        assertThat(resolver.resolveClientIp(untrusted)).isEqualTo("198.51.100.77");

        MockHttpServletRequest trusted = new MockHttpServletRequest();
        trusted.setRemoteAddr("10.0.0.5");
        trusted.addHeader("X-Forwarded-For", "9.9.9.9, 203.0.113.55");
        assertThat(resolver.resolveClientIp(trusted)).isEqualTo("203.0.113.55");
    }
}
