package com.almanara.edms.email.message.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.email.message.entity.EmailMessage;

/**
 * Status transitions are single conditional UPDATEs: Postgres row-locks the email, so of two concurrent callers
 * exactly one sees its condition hold (1 row updated) and the other gets 0.
 */
public interface EmailMessageRepository extends JpaRepository<EmailMessage, UUID> {

    /** QUEUED → PROCESSING, counting the attempt. 1 when this caller now owns the delivery. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("UPDATE EmailMessage e SET e.status = 'PROCESSING', e.processingStartedAt = :now,"
            + " e.attempts = e.attempts + 1, e.updatedAt = :now WHERE e.id = :id AND e.status = 'QUEUED'")
    int claim(@Param("id") UUID id, @Param("now") Instant now);

    /** PROCESSING → QUEUED: hands a delivery back (a retryable failure) so the next attempt can claim it. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("UPDATE EmailMessage e SET e.status = 'QUEUED', e.processingStartedAt = null, e.updatedAt = :now"
            + " WHERE e.id = :id AND e.status = 'PROCESSING'")
    int release(@Param("id") UUID id, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("UPDATE EmailMessage e SET e.status = 'SENT', e.sentAt = :now, e.provider = :provider,"
            + " e.providerMessageId = :providerMessageId, e.lastError = null, e.updatedAt = :now"
            + " WHERE e.id = :id AND e.status = 'PROCESSING'")
    int markSent(@Param("id") UUID id, @Param("provider") String provider,
            @Param("providerMessageId") String providerMessageId, @Param("now") Instant now);

    /** → FAILED from QUEUED or PROCESSING; a SENT email is never turned into FAILED. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("UPDATE EmailMessage e SET e.status = 'FAILED', e.failedAt = :now, e.lastError = :reason,"
            + " e.updatedAt = :now WHERE e.id = :id AND e.status IN ('QUEUED', 'PROCESSING')")
    int markFailed(@Param("id") UUID id, @Param("reason") String reason, @Param("now") Instant now);

    /**
     * Row-locks up to 100 deliveries left PROCESSING since before {@code cutoff} (a worker that died mid-send),
     * skipping rows another instance is recovering. Must run inside a transaction.
     */
    @Query(value = """
            SELECT id FROM email_messages
            WHERE status = 'PROCESSING' AND processing_started_at < :cutoff
            ORDER BY processing_started_at
            LIMIT 100
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<UUID> findAndLockStaleProcessing(@Param("cutoff") Instant cutoff);

    @Modifying
    @Query("UPDATE EmailAttachment a SET a.sha256 = :sha256 WHERE a.id = :id")
    int recordAttachmentHash(@Param("id") UUID id, @Param("sha256") String sha256);
}
