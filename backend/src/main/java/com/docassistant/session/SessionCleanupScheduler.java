package com.docassistant.session;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class SessionCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(SessionCleanupScheduler.class);

    private final SessionService sessionService;

    public SessionCleanupScheduler(SessionService sessionService) {
        this.sessionService = sessionService;
    }

    @Scheduled(fixedDelayString = "${app.session.cleanup-interval-ms:900000}")
    public void cleanupExpiredSessions() {
        int deleted = sessionService.purgeExpiredSessions();
        if (deleted > 0) {
            log.info("Purged {} expired anonymous session(s) and cascaded their documents, chunks, and caches.", deleted);
        }
    }
}
