package com.docassistant.session;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface SessionRepository extends JpaRepository<SessionEntity, UUID> {

    Optional<SessionEntity> findByIdAndExpiresAtAfter(UUID id, Instant now);

    @Modifying
    @Query("UPDATE SessionEntity s SET s.lastSeenAt = :now WHERE s.id = :id")
    int touchLastSeen(@Param("id") UUID id, @Param("now") Instant now);

    @Modifying
    @Query("UPDATE SessionEntity s SET s.docVersion = s.docVersion + 1 WHERE s.id = :id")
    int incrementDocVersion(@Param("id") UUID id);

    @Modifying
    @Query("DELETE FROM SessionEntity s WHERE s.expiresAt <= :now")
    int deleteExpiredSessions(@Param("now") Instant now);
}
