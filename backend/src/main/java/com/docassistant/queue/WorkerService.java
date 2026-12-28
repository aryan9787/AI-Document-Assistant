package com.docassistant.queue;

import com.docassistant.config.AppProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class WorkerService {

    private final WorkerRepository workerRepository;
    private final JobRepository jobRepository;
    private final AppProperties properties;

    public WorkerService(WorkerRepository workerRepository, JobRepository jobRepository, AppProperties properties) {
        this.workerRepository = workerRepository;
        this.jobRepository = jobRepository;
        this.properties = properties;
    }

    @Transactional
    public WorkerEntity registerWorker(String hostname) {
        Instant now = Instant.now();
        WorkerEntity worker = new WorkerEntity();
        worker.setHostname(hostname);
        worker.setStatus(WorkerStatus.ACTIVE);
        worker.setLastHeartbeat(now);
        worker.setCreatedAt(now);
        worker.setUpdatedAt(now);
        return workerRepository.save(worker);
    }

    /**
     * Records a live worker heartbeat and renews the lease on any RUNNING job owned by this worker,
     * preventing RecoveryScheduler from reclaiming legitimately long-running PDF ingestions.
     */
    @Transactional
    public void heartbeat(Long workerId) {
        Instant now = Instant.now();
        WorkerEntity worker = workerRepository.findById(workerId).orElse(null);
        if (worker == null || worker.getStatus() == WorkerStatus.DEAD) {
            return;
        }
        worker.setLastHeartbeat(now);
        worker.setUpdatedAt(now);
        workerRepository.save(worker);

        Instant extendedLease = now.plusSeconds(properties.getQueue().getLeaseSeconds());
        jobRepository.extendLeaseForWorker(workerId, extendedLease, now);
    }

    @Transactional(readOnly = true)
    public boolean isWorkerActive(Long workerId) {
        return workerRepository.findById(workerId)
                .map(w -> w.getStatus() == WorkerStatus.ACTIVE)
                .orElse(false);
    }

    @Transactional
    public void markDead(Long workerId) {
        workerRepository.findById(workerId).ifPresent(worker -> {
            worker.setStatus(WorkerStatus.DEAD);
            worker.setUpdatedAt(Instant.now());
            workerRepository.save(worker);
        });
    }
}
