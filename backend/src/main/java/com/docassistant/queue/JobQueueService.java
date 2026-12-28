package com.docassistant.queue;

import com.docassistant.config.AppProperties;
import com.docassistant.document.DocumentBlobRepository;
import com.docassistant.document.DocumentRepository;
import com.docassistant.document.DocumentStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL-backed durable job queue adapted and hardened from Concurrent-Job-Queue-Engine:
 * - Atomic claiming with FOR UPDATE SKIP LOCKED
 * - Exponential backoff retries
 * - Dedicated Dead Letter Queue (dead_letter_jobs)
 * - Worker-ownership checks on completion/failure
 * - Dead-worker and expired-lease recovery
 */
@Service
public class JobQueueService {

    public static final String TYPE_INGEST_DOCUMENT = "INGEST_DOCUMENT";
    private static final Logger log = LoggerFactory.getLogger(JobQueueService.class);

    private final JobRepository jobRepository;
    private final WorkerRepository workerRepository;
    private final DeadLetterJobRepository deadLetterJobRepository;
    private final DocumentRepository documentRepository;
    private final DocumentBlobRepository documentBlobRepository;
    private final AppProperties properties;

    public JobQueueService(
            JobRepository jobRepository,
            WorkerRepository workerRepository,
            DeadLetterJobRepository deadLetterJobRepository,
            DocumentRepository documentRepository,
            DocumentBlobRepository documentBlobRepository,
            AppProperties properties
    ) {
        this.jobRepository = jobRepository;
        this.workerRepository = workerRepository;
        this.deadLetterJobRepository = deadLetterJobRepository;
        this.documentRepository = documentRepository;
        this.documentBlobRepository = documentBlobRepository;
        this.properties = properties;
    }

    @Transactional
    public JobEntity enqueue(String type, UUID documentId, String payload) {
        return enqueue(type, documentId, payload, properties.getQueue().getMaxAttempts());
    }

    @Transactional
    public JobEntity enqueue(String type, UUID documentId, String payload, int maxAttempts) {
        Instant now = Instant.now();
        JobEntity job = new JobEntity();
        job.setType(type);
        job.setDocumentId(documentId);
        job.setPayload(payload);
        job.setStatus(JobStatus.PENDING);
        job.setAttempts(0);
        job.setMaxAttempts(maxAttempts);
        job.setRunAfter(now);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        return jobRepository.save(job);
    }

    @Transactional
    public Optional<JobEntity> claimNextJob(Long workerId) {
        WorkerEntity worker = workerRepository.findById(workerId).orElse(null);
        if (worker == null || worker.getStatus() != WorkerStatus.ACTIVE) {
            return Optional.empty();
        }

        Instant now = Instant.now();
        Optional<JobEntity> locked = jobRepository.findAndLockNextPendingJob(now);
        if (locked.isEmpty()) {
            return Optional.empty();
        }

        JobEntity job = locked.get();
        job.setStatus(JobStatus.RUNNING);
        job.setWorkerId(workerId);
        job.setLeaseExpiresAt(now.plusSeconds(properties.getQueue().getLeaseSeconds()));
        job.setUpdatedAt(now);
        return Optional.of(jobRepository.save(job));
    }

    @Transactional
    public boolean completeJob(Long jobId, Long workerId) {
        JobEntity job = jobRepository.findById(jobId).orElse(null);
        if (job == null || job.getStatus() != JobStatus.RUNNING || !workerId.equals(job.getWorkerId())) {
            log.warn("Ignoring completeJob for job {} by worker {} (ownership lost or job state changed)", jobId, workerId);
            return false;
        }
        job.setStatus(JobStatus.COMPLETED);
        job.setWorkerId(null);
        job.setLeaseExpiresAt(null);
        job.setLastError(null);
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);
        return true;
    }

    @Transactional
    public JobEntity failJob(Long jobId, Long workerId, String errorMessage) {
        JobEntity job = jobRepository.findById(jobId).orElse(null);
        if (job == null || job.getStatus() != JobStatus.RUNNING || !workerId.equals(job.getWorkerId())) {
            log.warn("Ignoring failJob for job {} by worker {} (ownership lost or job state changed)", jobId, workerId);
            return job;
        }
        return handleFailureOrDeadLetter(job, errorMessage, Instant.now());
    }

    @Transactional
    public int recoverDeadWorkers() {
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(properties.getQueue().getHeartbeatTimeoutSeconds());
        List<WorkerEntity> staleWorkers = workerRepository.findByStatusInAndLastHeartbeatBefore(
                List.of(WorkerStatus.ACTIVE, WorkerStatus.DRAINING), cutoff);

        int recoveredJobs = 0;
        for (WorkerEntity worker : staleWorkers) {
            List<JobEntity> orphaned = jobRepository.findAndLockRunningJobsForWorker(worker.getId());
            for (JobEntity job : orphaned) {
                handleFailureOrDeadLetter(job, "Worker " + worker.getId() + " stopped sending heartbeats", now);
                recoveredJobs++;
            }
            worker.setStatus(WorkerStatus.DEAD);
            worker.setUpdatedAt(now);
            workerRepository.save(worker);
        }
        return recoveredJobs;
    }

    @Transactional
    public int recoverExpiredLeases() {
        Instant now = Instant.now();
        List<JobEntity> expired = jobRepository.findAndLockExpiredRunningJobs(now);
        for (JobEntity job : expired) {
            handleFailureOrDeadLetter(job, "Job lease expired before completion", now);
        }
        return expired.size();
    }

    private JobEntity handleFailureOrDeadLetter(JobEntity job, String rawError, Instant now) {
        String error = truncateError(rawError);
        int nextAttempts = job.getAttempts() + 1;
        job.setAttempts(nextAttempts);
        job.setLastError(error);
        job.setWorkerId(null);
        job.setLeaseExpiresAt(null);
        job.setUpdatedAt(now);

        if (nextAttempts >= job.getMaxAttempts()) {
            job.setStatus(JobStatus.DEAD);
            jobRepository.save(job);

            DeadLetterJobEntity dlq = new DeadLetterJobEntity();
            dlq.setOriginalJobId(job.getId());
            dlq.setDocumentId(job.getDocumentId());
            dlq.setType(job.getType());
            dlq.setPayload(job.getPayload());
            dlq.setAttempts(nextAttempts);
            dlq.setLastError(error);
            dlq.setFailedAt(now);
            deadLetterJobRepository.save(dlq);

            markDocumentFailedIfLinked(job.getDocumentId(), error, now);
            log.warn("Job {} moved to dead_letter_jobs after {} attempt(s): {}", job.getId(), nextAttempts, error);
        } else {
            long delaySeconds = computeExponentialBackoffSeconds(nextAttempts);
            job.setStatus(JobStatus.PENDING);
            job.setRunAfter(now.plusSeconds(delaySeconds));
            jobRepository.save(job);
            log.info("Job {} scheduled for retry {}/{} in {}s", job.getId(), nextAttempts, job.getMaxAttempts(), delaySeconds);
        }
        return job;
    }

    public long computeExponentialBackoffSeconds(int attemptNumber) {
        int base = Math.max(1, properties.getQueue().getRetryBaseDelaySeconds());
        int max = Math.max(base, properties.getQueue().getRetryMaxDelaySeconds());
        long exponent = Math.max(0, Math.min(attemptNumber - 1, 16));
        long delay = base * (1L << exponent);
        return Math.min(delay, max);
    }

    private void markDocumentFailedIfLinked(UUID documentId, String error, Instant now) {
        if (documentId == null) {
            return;
        }
        documentRepository.findById(documentId).ifPresent(doc -> {
            doc.setStatus(DocumentStatus.FAILED);
            doc.setErrorMessage(error);
            doc.setUpdatedAt(now);
            documentRepository.save(doc);
        });
        documentBlobRepository.deleteById(documentId);
    }

    private String truncateError(String error) {
        if (error == null || error.isBlank()) {
            return "Unknown processing error";
        }
        String cleaned = error.trim();
        return cleaned.length() > 1000 ? cleaned.substring(0, 1000) : cleaned;
    }
}
