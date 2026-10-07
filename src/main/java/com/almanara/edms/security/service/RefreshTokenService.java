package com.almanara.edms.security.service;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.security.dto.ClientInfo;
import com.almanara.edms.security.entity.RefreshToken;
import com.almanara.edms.security.repository.RefreshTokenRepository;
import com.almanara.edms.security.util.TokenHasher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Opaque refresh tokens: hashed at rest, rotated on every use, grouped in families with reuse detection,
 * idle expiry + absolute session cap.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private final RefreshTokenRepository repository;
    private final AuditLogService auditLogService;

    @Value("${app.jwt.refresh-token-ttl-days:7}")
    private long idleTtlDays;

    @Value("${app.jwt.refresh-token-max-session-days:30}")
    private long maxSessionDays;

    /** Concurrent refresh calls (two tabs, retries) inside this window are rejected without nuking the family. */
    @Value("${app.jwt.refresh-reuse-grace-seconds:10}")
    private long reuseGraceSeconds;

    public record Rotated(String rawToken, UUID userId) {}

    /** Called at login: starts a new family. Returns the RAW token (only time it exists in plaintext). */
    @Transactional
    public String issueNewFamily(UUID userId, ClientInfo client) {
        Instant now = Instant.now();
        return persist(userId, UUID.randomUUID(), now, now.plus(Duration.ofDays(maxSessionDays)), client);
    }

    /**
     * Exchanges a valid refresh token for a new one in the same family.
     * noRollbackFor is REQUIRED: on reuse detection we revoke the family and then throw 401;
     * without it the exception would roll back the revocation.
     */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public Rotated rotate(String rawToken, ClientInfo client) {
        if (rawToken == null || rawToken.isBlank()) {
            throw invalid();
        }
        Instant now = Instant.now();

        String hash = TokenHasher.sha256Hex(rawToken);
        // Lock order users -> refresh_tokens, the same as SessionRevocationService (see lockOwnerForShare).
        if (repository.lockOwnerForShare(hash).isEmpty()) {
            throw invalid();
        }
        RefreshToken current = repository.findByTokenHashForUpdate(hash)
                .orElseThrow(RefreshTokenService::invalid);

        if (current.getRevokedAt() != null) {
            throw invalid();
        }

        if (current.getRotatedAt() != null) {
            // Token was already exchanged once and is being presented again.
            if (current.getRotatedAt().plusSeconds(reuseGraceSeconds).isBefore(now)) {
                log.warn("Refresh token reuse detected (user={}, family={}, ip={}) - revoking family",
                        current.getUserId(), current.getFamilyId(), client.ipAddress());
                repository.revokeFamily(current.getFamilyId(), now);
                // Own transaction: the event must be kept whatever the caller does with the 401 below.
                auditLogService.logSecurityEventInNewTransaction("User", current.getUserId().toString(),
                        "REFRESH_TOKEN_REUSE", null, null, Map.of("familyId", current.getFamilyId().toString()));
            }
            throw invalid();
        }

        if (!current.getExpiresAt().isAfter(now) || !current.getFamilyExpiresAt().isAfter(now)) {
            throw invalid();
        }

        // A session that started at or before the user's tokensValidAfter was revoked, even if one of its tokens
        // escaped the bulk revocation.
        if (repository.isFamilyRevokedByUser(current.getFamilyId(), current.getUserId())) {
            throw invalid();
        }

        current.setRotatedAt(now);
        String next = persist(current.getUserId(), current.getFamilyId(), now, current.getFamilyExpiresAt(), client);
        return new Rotated(next, current.getUserId());
    }

    /** Logout of one session (whole family). Unknown tokens are ignored silently. Returns the session owner. */
    @Transactional
    public Optional<UUID> revokeFamilyOf(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        return repository.findByTokenHash(TokenHasher.sha256Hex(rawToken)).map(t -> {
            repository.revokeFamily(t.getFamilyId(), Instant.now());
            return t.getUserId();
        });
    }

    /** Logout everywhere / user disabled / deleted / password changed. */
    @Transactional
    public void revokeAllForUser(UUID userId) {
        repository.revokeAllForUser(userId, Instant.now());
    }

    /** Requires @EnableScheduling. Keeps the table small; expired families are useless for reuse detection. */
    @Scheduled(cron = "${app.jwt.refresh-purge-cron:0 30 3 * * *}")
    @Transactional
    public void purgeExpired() {
        int n = repository.deleteExpired(Instant.now().minus(Duration.ofDays(1)));
        if (n > 0) {
            log.info("Purged {} expired refresh tokens", n);
        }
    }

    private String persist(UUID userId, UUID familyId, Instant now, Instant familyExpiresAt, ClientInfo client) {
        String raw = TokenHasher.newOpaqueToken();
        Instant idleExpiry = now.plus(Duration.ofDays(idleTtlDays));

        RefreshToken t = new RefreshToken();
        t.setUserId(userId);
        t.setFamilyId(familyId);
        t.setTokenHash(TokenHasher.sha256Hex(raw));
        t.setCreatedAt(now);
        t.setExpiresAt(idleExpiry.isBefore(familyExpiresAt) ? idleExpiry : familyExpiresAt);
        t.setFamilyExpiresAt(familyExpiresAt);
        t.setUserAgent(truncate(client == null ? null : client.userAgent(), 255));
        t.setIpAddress(truncate(client == null ? null : client.ipAddress(), 45));
        repository.save(t);
        return raw;
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    /** One generic error for every failure mode: no oracle for attackers. */
    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid refresh token");
    }
}