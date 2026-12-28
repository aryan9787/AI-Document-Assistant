package com.docassistant.queue;

import com.docassistant.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Background worker loop with an independent heartbeat scheduler thread so long-running
 * document ingestion jobs never starve heartbeats or lose their lease prematurely.
 */
public class WorkerThread implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(WorkerThread.class);

    private final Long workerId;
    private final JobQueueService jobQueueService;
    private final WorkerService workerService;
    private final HandlerRegistry handlerRegistry;
    private final AppProperties properties;

    private volatile boolean running = true;
    private ScheduledExecutorService heartbeatExecutor;

    public WorkerThread(
            Long workerId,
            JobQueueService jobQueueService,
            WorkerService workerService,
            HandlerRegistry handlerRegistry,
            AppProperties properties
    ) {
        this.workerId = workerId;
        this.jobQueueService = jobQueueService;
        this.workerService = workerService;
        this.handlerRegistry = handlerRegistry;
        this.properties = properties;
    }

    @Override
    public void run() {
        int heartbeatInterval = Math.max(2, properties.getQueue().getHeartbeatIntervalSeconds());
        heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "worker-heartbeat-" + workerId);
            t.setDaemon(true);
            return t;
        });
        heartbeatExecutor.scheduleAtFixedRate(() -> {
            try {
                workerService.heartbeat(workerId);
            } catch (Exception ex) {
                log.warn("Heartbeat failed for worker {}: {}", workerId, ex.getMessage());
            }
        }, 0, heartbeatInterval, TimeUnit.SECONDS);

        long pollIntervalMs = Math.max(100L, properties.getQueue().getPollIntervalMs());
        try {
            while (running && !Thread.currentThread().isInterrupted()) {
                try {
                    if (!workerService.isWorkerActive(workerId)) {
                        log.info("Worker {} is no longer ACTIVE; stopping loop.", workerId);
                        break;
                    }

                    Optional<JobEntity> claimed = jobQueueService.claimNextJob(workerId);
                    if (claimed.isEmpty()) {
                        Thread.sleep(pollIntervalMs);
                        continue;
                    }

                    JobEntity job = claimed.get();
                    executeJob(job);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception ex) {
                    log.error("Unexpected error in worker {} loop", workerId, ex);
                    sleepQuietly(pollIntervalMs);
                }
            }
        } finally {
            heartbeatExecutor.shutdownNow();
            workerService.markDead(workerId);
            log.info("Worker {} stopped cleanly.", workerId);
        }
    }

    private void executeJob(JobEntity job) {
        try {
            JobHandler handler = handlerRegistry.getRequiredHandler(job.getType());
            handler.execute(job);
            jobQueueService.completeJob(job.getId(), workerId);
            log.info("Worker {} completed job {} (type={})", workerId, job.getId(), job.getType());
        } catch (Exception ex) {
            log.warn("Worker {} failed job {} (type={}): {}", workerId, job.getId(), job.getType(), ex.getMessage());
            jobQueueService.failJob(job.getId(), workerId, ex.getMessage());
        }
    }

    public void stop() {
        running = false;
    }

    public Long getWorkerId() {
        return workerId;
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
