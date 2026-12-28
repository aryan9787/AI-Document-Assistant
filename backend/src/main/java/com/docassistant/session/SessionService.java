package com.docassistant.session;

import com.docassistant.config.AppProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

@Service
public class SessionService {

    public static final String SESSION_ID_ATTR = "docassistant.sessionId";

    private final SessionRepository sessionRepository;
    private final AppProperties properties;

    public SessionService(SessionRepository sessionRepository, AppProperties properties) {
        this.sessionRepository = sessionRepository;
        this.properties = properties;
    }

    @Transactional
    public SessionResolution resolveOrCreate(String rawCookieValue) {
        Instant now = Instant.now();
        if (rawCookieValue != null && !rawCookieValue.isBlank()) {
            try {
                UUID parsed = UUID.fromString(rawCookieValue.trim());
                Optional<SessionEntity> existing = sessionRepository.findByIdAndExpiresAtAfter(parsed, now);
                if (existing.isPresent()) {
                    sessionRepository.touchLastSeen(parsed, now);
                    return new SessionResolution(existing.get(), false);
                }
            } catch (IllegalArgumentException ignored) {
                // Malformed cookie value; issue a fresh session.
            }
        }

        UUID newId = UUID.randomUUID();
        Instant expiresAt = now.plus(properties.getSession().getTtlHours(), ChronoUnit.HOURS);
        SessionEntity created = sessionRepository.save(new SessionEntity(newId, now, expiresAt));
        return new SessionResolution(created, true);
    }

    @Transactional
    public void bumpDocVersion(UUID sessionId) {
        sessionRepository.incrementDocVersion(sessionId);
    }

    @Transactional(readOnly = true)
    public long getDocVersion(UUID sessionId) {
        return sessionRepository.findById(sessionId)
                .map(SessionEntity::getDocVersion)
                .orElse(0L);
    }

    @Transactional
    public int purgeExpiredSessions() {
        return sessionRepository.deleteExpiredSessions(Instant.now());
    }

    public record SessionResolution(SessionEntity session, boolean newlyCreated) {
    }
}
