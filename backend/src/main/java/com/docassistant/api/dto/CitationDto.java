package com.docassistant.api.dto;

import java.util.UUID;

public record CitationDto(
        int index,
        UUID documentId,
        String fileName,
        int pageNumber,
        String excerpt,
        double similarity
) {
}
