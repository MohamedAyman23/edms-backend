package com.almanara.edms.common.outbox.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.outbox.entity.OutboxMessage;

public interface OutboxRepository extends JpaRepository<OutboxMessage, UUID> {

    /**
     * Selects and row-locks up to 100 PENDING messages, skipping any rows
     * already locked by another instance's concurrent poll.
     * <p>
     * This is what makes it safe to run {@code publishPendingMessages()} on
     * every application instance simultaneously: with N replicas polling
     * every 5s, each tick now partitions the pending set across instances
     * instead of every instance grabbing (and trying to publish) the same
     * rows. No distributed lock service needed — Postgres does this natively.
     * <p>
     * Must only ever be called from within an open transaction (the lock is
     * held for the duration of that transaction and released on commit).
     */
    @Query(value = """
            SELECT * FROM outbox_messages
            WHERE status = 'PENDING' AND created_at < :cutoff
            ORDER BY created_at ASC
            LIMIT 100
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxMessage> findAndLockPendingMessages(@Param("cutoff") Instant cutoff);

    /** Messages of one type in one status after exactly {@code attempts} attempts (e.g. those that just used the last). */
    List<OutboxMessage> findByStatusAndTypeAndAttempts(OutboxMessage.Status status, String type, int attempts);

    @Query("SELECT o FROM OutboxMessage o WHERE o.aggregateId = :aggregateId AND o.type = :type ORDER BY o.createdAt DESC")
    List<OutboxMessage> findByAggregateIdAndType(@Param("aggregateId") UUID aggregateId, @Param("type") String type);

    @Modifying
    @Transactional
    @Query("UPDATE OutboxMessage o SET o.status = 'SENT', o.sentAt = :sentAt WHERE o.id = :id")
    int markAsSent(@Param("id") UUID id, @Param("sentAt") Instant sentAt);

    @Modifying
    @Transactional
    @Query("UPDATE OutboxMessage o SET o.status = 'FAILED', o.attempts = o.attempts + 1, o.lastError = :error WHERE o.id = :id")
    int markAsFailed(@Param("id") UUID id, @Param("error") String error);

    /**
     * FAILED messages that haven't exceeded the retry ceiling, reset back
     * to PENDING so the next publishPendingMessages() tick picks them up
     * again. Bounded by maxAttempts so a permanently-broken payload
     * doesn't loop forever — it stays FAILED once attempts are exhausted.
     */
    @Modifying
    @Transactional
    @Query("UPDATE OutboxMessage o SET o.status = 'PENDING' " +
            "WHERE o.status = 'FAILED' AND o.attempts < :maxAttempts AND o.updatedAt < :cutoff")
    int resetFailedToPending(@Param("maxAttempts") int maxAttempts, @Param("cutoff") Instant cutoff);

    /**
     * Cleanup for the daily purge job — keeps the table (and its partial
     * index) small indefinitely instead of growing forever.
     */
    @Modifying
    @Transactional
    int deleteByStatusAndSentAtBefore(OutboxMessage.Status status, Instant cutoff);
}