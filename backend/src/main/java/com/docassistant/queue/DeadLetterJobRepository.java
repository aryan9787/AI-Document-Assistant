package com.docassistant.queue;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DeadLetterJobRepository extends JpaRepository<DeadLetterJobEntity, Long> {

    List<DeadLetterJobEntity> findByOriginalJobId(Long originalJobId);
}
