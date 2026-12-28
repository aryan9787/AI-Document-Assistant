package com.docassistant.document;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DocumentRepository extends JpaRepository<DocumentEntity, UUID> {

    List<DocumentEntity> findBySessionIdOrderByCreatedAtDesc(UUID sessionId);

    Optional<DocumentEntity> findByIdAndSessionId(UUID id, UUID sessionId);

    long countBySessionId(UUID sessionId);
}
