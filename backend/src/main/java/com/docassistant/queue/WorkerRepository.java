package com.docassistant.queue;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface WorkerRepository extends JpaRepository<WorkerEntity, Long> {

    List<WorkerEntity> findByStatusInAndLastHeartbeatBefore(Collection<WorkerStatus> statuses, Instant threshold);
}
