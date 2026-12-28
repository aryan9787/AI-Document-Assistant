package com.docassistant.queue;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class HandlerRegistry {

    private final Map<String, JobHandler> handlers = new ConcurrentHashMap<>();

    public HandlerRegistry(List<JobHandler> handlerList) {
        for (JobHandler handler : handlerList) {
            handlers.put(handler.getType(), handler);
        }
    }

    public Optional<JobHandler> findHandler(String type) {
        return Optional.ofNullable(handlers.get(type));
    }

    public JobHandler getRequiredHandler(String type) {
        JobHandler handler = handlers.get(type);
        if (handler == null) {
            throw new IllegalStateException("No JobHandler registered for type: " + type);
        }
        return handler;
    }

    public void register(JobHandler handler) {
        handlers.put(handler.getType(), handler);
    }
}
