package com.docassistant.api.dto;

import java.util.List;

public record QuestionResponse(
        String answer,
        List<CitationDto> citations,
        boolean refused,
        boolean cacheHit,
        double topSimilarity,
        long latencyMs,
        String aiProvider,
        boolean fallbackUsed
) {
}
