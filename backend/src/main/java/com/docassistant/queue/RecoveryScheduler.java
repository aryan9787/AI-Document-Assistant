package com.docassistant.queue;

import com.docassistant.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class RecoveryScheduler {

    private static final Logger log = LoggerFactory.getLogger(RecoveryScheduler.class);

    private final JobQueueService jobQueueService;
    private final AppProperties properties;

    public RecoveryScheduler(JobQueueService jobQueueService, AppProperties properties) {
        this.jobQueueService = jobQueueService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${app.queue.recovery-interval-ms:30000}")
    public void recoverStuckWork() {
        if (!properties.getQueue().isEnabled()) {
            return;
        }
        int fromDeadWorkers = jobQueueService.recoverDeadWorkers();
        int fromExpiredLeases = jobQueueService.recoverExpiredLeases();
        if (fromDeadWorkers > 0 || fromExpiredLeases > 0) {
            log.info("Recovery sweep re-queued/dead-lettered {} dead-worker job(s) and {} expired-lease job(s).",
                    fromDeadWorkers, fromExpiredLeases);
        }
    }
}
