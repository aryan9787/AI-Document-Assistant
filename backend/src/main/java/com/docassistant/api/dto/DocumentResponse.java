package com.docassistant.api.dto;

import com.docassistant.document.DocumentEntity;
import com.docassistant.document.DocumentStatus;

import java.time.Instant;
import java.util.UUID;

public record DocumentResponse(
        UUID id,
        String fileName,
        long sizeBytes,
        int pageCount,
        DocumentStatus status,
        String errorMessage,
        String aiProvider,
        Instant createdAt,
        Instant updatedAt
) {
    public static DocumentResponse from(DocumentEntity entity) {
        return new DocumentResponse(
                entity.getId(),
                entity.getOriginalFilename(),
                entity.getSizeBytes(),
                entity.getPageCount(),
                entity.getStatus(),
                entity.getErrorMessage(),
                entity.getAiProvider(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
