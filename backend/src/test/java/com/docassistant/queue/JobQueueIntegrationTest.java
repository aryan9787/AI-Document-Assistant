package com.docassistant.queue;

import com.docassistant.document.DocumentBlobEntity;
import com.docassistant.document.DocumentBlobRepository;
import com.docassistant.document.DocumentEntity;
import com.docassistant.document.DocumentRepository;
import com.docassistant.document.DocumentStatus;
import com.docassistant.session.SessionEntity;
import com.docassistant.session.SessionRepository;
import com.docassistant.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class JobQueueIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private JobQueueService jobQueueService;

    @Autowired
    private WorkerService workerService;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private WorkerRepository workerRepository;

    @Autowired
    private DeadLetterJobRepository deadLetterJobRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentBlobRepository documentBlobRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanQueueTables() {
        jdbcTemplate.execute("DELETE FROM dead_letter_jobs");
        jdbcTemplate.execute("DELETE FROM jobs");
        jdbcTemplate.execute("DELETE FROM workers");
        jdbcTemplate.execute("DELETE FROM sessions");
    }

    @Test
    void concurrentWorkersClaimDistinctJobsWithoutDuplicatesUsingSkipLocked() throws Exception {
        int jobCount = 10;
        for (int i = 0; i < jobCount; i++) {
            jobQueueService.enqueue("TEST_JOB", null, "{\"index\":" + i + "}", 3);
        }

        List<WorkerEntity> workers = new ArrayList<>();
        for (int i = 0; i < jobCount; i++) {
            workers.add(workerService.registerWorker("worker-" + i));
        }

        ExecutorService pool = Executors.newFixedThreadPool(jobCount);
        CountDownLatch ready = new CountDownLatch(jobCount);
        CountDownLatch go = new CountDownLatch(1);
        Set<Long> claimedJobIds = ConcurrentHashMap.newKeySet();

        List<Callable<Optional<JobEntity>>> tasks = new ArrayList<>();
        for (WorkerEntity worker : workers) {
            tasks.add(() -> {
                ready.countDown();
                go.await();
                Optional<JobEntity> claimed = jobQueueService.claimNextJob(worker.getId());
                claimed.ifPresent(j -> {
                    boolean added = claimedJobIds.add(j.getId());
                    assertThat(added).as("Job must never be claimed by two workers").isTrue();
                });
                return claimed;
            });
        }

        List<Future<Optional<JobEntity>>> futures = new ArrayList<>();
        for (Callable<Optional<JobEntity>> task : tasks) {
            futures.add(pool.submit(task));
        }
        ready.await();
        go.countDown();
        for (Future<Optional<JobEntity>> f : futures) {
            f.get();
        }
        pool.shutdown();

        assertThat(claimedJobIds).hasSize(jobCount);
    }

    @Test
    void retriesWithExponentialBackoffAndMovesToDeadLetterQueueAfterMaxAttempts() {
        UUID sessionId = UUID.randomUUID();
        Instant now = Instant.now();
        sessionRepository.save(new SessionEntity(sessionId, now, now.plusSeconds(3600)));

        UUID docId = UUID.randomUUID();
        DocumentEntity doc = new DocumentEntity();
        doc.setId(docId);
        doc.setSessionId(sessionId);
        doc.setOriginalFilename("broken.pdf");
        doc.setContentSha256("a".repeat(64));
        doc.setSizeBytes(100);
        doc.setPageCount(1);
        doc.setStatus(DocumentStatus.QUEUED);
        doc.setCreatedAt(now);
        doc.setUpdatedAt(now);
        documentRepository.save(doc);
        documentBlobRepository.save(new DocumentBlobEntity(docId, new byte[]{1, 2, 3}, now));

        WorkerEntity worker = workerService.registerWorker("retry-worker");
        JobEntity job = jobQueueService.enqueue(JobQueueService.TYPE_INGEST_DOCUMENT, docId, "{}", 3);

        // Attempt 1 fails -> PENDING with ~5s backoff
        JobEntity claimed1 = jobQueueService.claimNextJob(worker.getId()).orElseThrow();
        Instant beforeFail1 = Instant.now();
        JobEntity afterFail1 = jobQueueService.failJob(claimed1.getId(), worker.getId(), "Temporary network timeout");
        assertThat(afterFail1.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(afterFail1.getAttempts()).isEqualTo(1);
        assertThat(afterFail1.getWorkerId()).isNull();
        long delay1 = Duration.between(beforeFail1, afterFail1.getRunAfter()).getSeconds();
        assertThat(delay1).isBetween(4L, 6L);

        // Make immediately runnable and fail attempt 2 -> PENDING with ~10s backoff (exponential!)
        afterFail1.setRunAfter(Instant.now().minusSeconds(1));
        jobRepository.save(afterFail1);
        JobEntity claimed2 = jobQueueService.claimNextJob(worker.getId()).orElseThrow();
        Instant beforeFail2 = Instant.now();
        JobEntity afterFail2 = jobQueueService.failJob(claimed2.getId(), worker.getId(), "Second failure");
        assertThat(afterFail2.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(afterFail2.getAttempts()).isEqualTo(2);
        long delay2 = Duration.between(beforeFail2, afterFail2.getRunAfter()).getSeconds();
        assertThat(delay2).isBetween(9L, 11L);

        // Attempt 3 fails -> DEAD + row in dead_letter_jobs + linked document FAILED + blob deleted
        afterFail2.setRunAfter(Instant.now().minusSeconds(1));
        jobRepository.save(afterFail2);
        JobEntity claimed3 = jobQueueService.claimNextJob(worker.getId()).orElseThrow();
        JobEntity afterFail3 = jobQueueService.failJob(claimed3.getId(), worker.getId(), "Permanent parse error");

        assertThat(afterFail3.getStatus()).isEqualTo(JobStatus.DEAD);
        assertThat(afterFail3.getAttempts()).isEqualTo(3);

        List<DeadLetterJobEntity> dlqEntries = deadLetterJobRepository.findByOriginalJobId(job.getId());
        assertThat(dlqEntries).hasSize(1);
        assertThat(dlqEntries.get(0).getLastError()).isEqualTo("Permanent parse error");

        DocumentEntity failedDoc = documentRepository.findById(docId).orElseThrow();
        assertThat(failedDoc.getStatus()).isEqualTo(DocumentStatus.FAILED);
        assertThat(failedDoc.getErrorMessage()).isEqualTo("Permanent parse error");
        assertThat(documentBlobRepository.existsById(docId)).isFalse();
    }

    @Test
    void recoversJobsFromDeadWorkersAndExpiredLeasesAndPreventsStaleCompletion() {
        WorkerEntity crashedWorker = workerService.registerWorker("crashed-worker");
        WorkerEntity healthyWorker = workerService.registerWorker("healthy-worker");

        JobEntity job1 = jobQueueService.enqueue("TEST_JOB", null, "{\"n\":1}", 3);
        JobEntity claimed1 = jobQueueService.claimNextJob(crashedWorker.getId()).orElseThrow();

        // Simulate crashed worker with stale heartbeat (older than 60s timeout)
        crashedWorker.setLastHeartbeat(Instant.now().minusSeconds(120));
        workerRepository.save(crashedWorker);

        int recoveredFromDead = jobQueueService.recoverDeadWorkers();
        assertThat(recoveredFromDead).isEqualTo(1);
        assertThat(workerRepository.findById(crashedWorker.getId()).orElseThrow().getStatus())
                .isEqualTo(WorkerStatus.DEAD);

        // Stale crashed worker trying to complete the recovered job must be rejected
        assertThat(jobQueueService.completeJob(claimed1.getId(), crashedWorker.getId())).isFalse();

        // Now test expired lease recovery on healthy worker
        JobEntity job2 = jobQueueService.enqueue("TEST_JOB", null, "{\"n\":2}", 3);
        JobEntity claimed2 = jobQueueService.claimNextJob(healthyWorker.getId()).orElseThrow();
        assertThat(claimed2.getId()).isEqualTo(job2.getId());

        claimed2.setLeaseExpiresAt(Instant.now().minusSeconds(10));
        jobRepository.save(claimed2);

        int recoveredExpired = jobQueueService.recoverExpiredLeases();
        assertThat(recoveredExpired).isEqualTo(1);

        JobEntity reloaded = jobRepository.findById(job2.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(reloaded.getAttempts()).isEqualTo(1);
        assertThat(reloaded.getWorkerId()).isNull();
    }
}
