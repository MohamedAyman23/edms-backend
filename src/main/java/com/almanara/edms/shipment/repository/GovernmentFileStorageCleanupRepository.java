package com.almanara.edms.shipment.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.almanara.edms.shipment.entity.GovernmentFileStorageCleanup;

public interface GovernmentFileStorageCleanupRepository extends JpaRepository<GovernmentFileStorageCleanup, UUID> {

    /** The open cleanups that are due, oldest first. A claimed one is not due until its claim lease ends. */
    @Query(value = """
            SELECT id FROM edms.government_file_storage_cleanups
            WHERE status <> 'COMPLETED' AND next_attempt_at <= :now
            ORDER BY next_attempt_at
            LIMIT :limit
            """, nativeQuery = true)
    List<UUID> findDueIds(@Param("now") Instant now, @Param("limit") int limit);

    /**
     * Locks one open cleanup that is due, for the rest of the transaction, or returns nothing if it is completed,
     * not due (a worker holding an id read earlier must not skip the backoff or claim lease another worker just set),
     * or another transaction is working on it right now (SKIP LOCKED), so two instances never claim it at once.
     */
    @Query(value = """
            SELECT * FROM edms.government_file_storage_cleanups
            WHERE id = :id AND status <> 'COMPLETED' AND next_attempt_at <= :now
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<GovernmentFileStorageCleanup> lockOpen(@Param("id") UUID id, @Param("now") Instant now);

    /** Locks the cleanup, waiting for another holder: recording a claimed attempt, and an upload's commit fence. */
    @Query(value = "SELECT * FROM edms.government_file_storage_cleanups WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<GovernmentFileStorageCleanup> lockById(@Param("id") UUID id);

    /**
     * Makes an upload intent due now, if no worker has touched it yet: its upload failed after the object write
     * returned, so no write of it can still be in flight. 1 if it was moved.
     */
    @Modifying
    @Query(value = """
            UPDATE edms.government_file_storage_cleanups SET next_attempt_at = :now, updated_at = now()
            WHERE id = :id AND reason = 'UPLOAD_INTENT' AND status = 'PENDING' AND attempts = 0
            AND claim_token IS NULL AND next_attempt_at > :now
            """, nativeQuery = true)
    int makeDue(@Param("id") UUID id, @Param("now") Instant now);

    /**
     * The operational signals in one row: open count, FAILED count, age in seconds of the oldest open cleanup (0 if
     * none) and the epoch second of the latest completion (0 if none). Each part is served by a partial index.
     */
    @Query(value = """
            SELECT
              (SELECT count(*) FROM edms.government_file_storage_cleanups WHERE status <> 'COMPLETED'),
              (SELECT count(*) FROM edms.government_file_storage_cleanups
                 WHERE status <> 'COMPLETED' AND status = 'FAILED'),
              (SELECT coalesce(floor(extract(epoch FROM (now() - min(created_at)))), 0)
                 FROM edms.government_file_storage_cleanups WHERE status <> 'COMPLETED'),
              (SELECT coalesce(floor(extract(epoch FROM max(completed_at))), 0)
                 FROM edms.government_file_storage_cleanups WHERE status = 'COMPLETED')
            """, nativeQuery = true)
    List<Object[]> signals();

    /**
     * Retention (L5): deletes at most {@code limit} COMPLETED cleanups that completed before {@code cutoff}, oldest
     * first, skipping rows another transaction holds. Open (PENDING or FAILED) cleanups are never selected.
     */
    @Modifying
    @Query(value = """
            DELETE FROM edms.government_file_storage_cleanups WHERE id IN (
              SELECT id FROM edms.government_file_storage_cleanups
              WHERE status = 'COMPLETED' AND completed_at < :cutoff
              ORDER BY completed_at
              LIMIT :limit
              FOR UPDATE SKIP LOCKED)
            """, nativeQuery = true)
    int deleteCompletedBefore(@Param("cutoff") Instant cutoff, @Param("limit") int limit);
}
