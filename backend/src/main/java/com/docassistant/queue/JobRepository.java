package com.docassistant.queue;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface JobRepository extends JpaRepository<JobEntity, Long> {

    @Query(value = """
            SELECT * FROM jobs
            WHERE status = 'PENDING'
              AND run_after <= :now
            ORDER BY run_after ASC, id ASC
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<JobEntity> findAndLockNextPendingJob(@Param("now") Instant now);

    @Query(value = """
            SELECT * FROM jobs
            WHERE status = 'RUNNING'
              AND lease_expires_at IS NOT NULL
              AND lease_expires_at < :now
            ORDER BY lease_expires_at ASC
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<JobEntity> findAndLockExpiredRunningJobs(@Param("now") Instant now);

    @Query(value = """
            SELECT * FROM jobs
            WHERE worker_id = :workerId
              AND status = 'RUNNING'
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<JobEntity> findAndLockRunningJobsForWorker(@Param("workerId") Long workerId);

    @Modifying
    @Query("""
            UPDATE JobEntity j
            SET j.leaseExpiresAt = :newLeaseExpiresAt,
                j.updatedAt = :now
            WHERE j.workerId = :workerId
              AND j.status = com.docassistant.queue.JobStatus.RUNNING
            """)
    int extendLeaseForWorker(
            @Param("workerId") Long workerId,
            @Param("newLeaseExpiresAt") Instant newLeaseExpiresAt,
            @Param("now") Instant now
    );
}
