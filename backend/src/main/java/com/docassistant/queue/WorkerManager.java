package com.docassistant.queue;

import com.docassistant.config.AppProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class WorkerManager {

    private static final Logger log = LoggerFactory.getLogger(WorkerManager.class);

    private final JobQueueService jobQueueService;
    private final WorkerService workerService;
    private final HandlerRegistry handlerRegistry;
    private final AppProperties properties;

    private final List<WorkerThread> activeWorkers = new CopyOnWriteArrayList<>();
    private final AtomicInteger threadCounter = new AtomicInteger(1);
    private ExecutorService executorService;

    public WorkerManager(
            JobQueueService jobQueueService,
            WorkerService workerService,
            HandlerRegistry handlerRegistry,
            AppProperties properties
    ) {
        this.jobQueueService = jobQueueService;
        this.workerService = workerService;
        this.handlerRegistry = handlerRegistry;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startWorkersOnStartup() {
        if (!properties.getQueue().isEnabled()) {
            log.info("Background job queue workers are disabled (app.queue.enabled=false).");
            return;
        }
        int workerCount = Math.max(1, properties.getQueue().getWorkerCount());
        executorService = Executors.newFixedThreadPool(workerCount, r -> {
            Thread t = new Thread(r, "job-worker-" + threadCounter.getAndIncrement());
            t.setDaemon(false);
            return t;
        });

        String host = resolveHost();
        for (int i = 1; i <= workerCount; i++) {
            String workerName = host + "-worker-" + i;
            WorkerEntity registered = workerService.registerWorker(workerName);
            WorkerThread workerThread = new WorkerThread(
                    registered.getId(),
                    jobQueueService,
                    workerService,
                    handlerRegistry,
                    properties
            );
            activeWorkers.add(workerThread);
            executorService.submit(workerThread);
            log.info("Started background worker {} (id={})", workerName, registered.getId());
        }
    }

    @PreDestroy
    public void shutdown() {
        for (WorkerThread worker : activeWorkers) {
            worker.stop();
        }
        if (executorService != null) {
            executorService.shutdown();
            try {
                if (!executorService.awaitTermination(10, TimeUnit.SECONDS)) {
                    executorService.shutdownNow();
                }
            } catch (InterruptedException ex) {
                executorService.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    private String resolveHost() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception ex) {
            return "app";
        }
    }
}
