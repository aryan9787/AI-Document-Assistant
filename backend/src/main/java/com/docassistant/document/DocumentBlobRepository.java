package com.docassistant.document;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface DocumentBlobRepository extends JpaRepository<DocumentBlobEntity, UUID> {
}
