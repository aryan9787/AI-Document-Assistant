package com.docassistant.ratelimit;

import java.time.temporal.ChronoUnit;

public enum RateLimitScope {
    ALL_API_IP_MINUTE(ChronoUnit.MINUTES, "API requests per minute"),
    QUESTIONS_IP_MINUTE(ChronoUnit.MINUTES, "Questions per minute"),
    QUESTIONS_IP_DAY(ChronoUnit.DAYS, "Questions per day (your IP)"),
    UPLOADS_IP_DAY(ChronoUnit.DAYS, "Uploads per day (your IP)"),
    QUESTIONS_GLOBAL_DAY(ChronoUnit.DAYS, "Application-wide questions per day"),
    UPLOADS_GLOBAL_DAY(ChronoUnit.DAYS, "Application-wide uploads per day"),
    PAGES_GLOBAL_DAY(ChronoUnit.DAYS, "Application-wide pages ingested per day");

    private final ChronoUnit windowUnit;
    private final String description;

    RateLimitScope(ChronoUnit windowUnit, String description) {
        this.windowUnit = windowUnit;
        this.description = description;
    }

    public ChronoUnit getWindowUnit() {
        return windowUnit;
    }

    public String getDescription() {
        return description;
    }
}
