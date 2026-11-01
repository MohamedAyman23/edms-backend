package com.almanara.edms.document.signature.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.signature.entity.Signature;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SignatureRepository extends BaseRepository<Signature, UUID> {

    /**
     * Non-paginated active list — kept for internal use (dropdowns,
     * owner-scoped validations). The API listing endpoint uses the
     * Page<> variant below, which supports bounded per-page Redis
     * cache entries.
     */
    List<Signature> findByOwnerUsernameAndActiveTrueOrderByCreatedAtDesc(String ownerUsername);

    /**
     * Paginated active list. The caller (service) forces the Sort so
     * the Redis cache key stays deterministic — a client passing
     * ?sort=label would otherwise fragment the cache.
     */
    Page<Signature> findByOwnerUsernameAndActiveTrue(String ownerUsername, Pageable pageable);

    /**
     * Paginated trash list. Sort is forced to "updatedAt DESC" by the
     * service so the most recently deleted item appears first on
     * page 0.
     */
    Page<Signature> findByOwnerUsernameAndActiveFalse(String ownerUsername, Pageable pageable);

    Optional<Signature> findByIdAndOwnerUsernameAndActiveTrue(UUID id, String ownerUsername);

    /**
     * Owner-scoped fetch WITHOUT the active filter. Used by
     * getOwnedOrThrow so the owner can view their own soft-deleted
     * signature's image in the trash list. Another user's signature
     * always 404s regardless of active state.
     */
    Optional<Signature> findByIdAndOwnerUsername(UUID id, String ownerUsername);

    Optional<Signature> findByOwnerUsernameAndDefaultSignatureTrueAndActiveTrue(String ownerUsername);

    /**
     * Reserved for the future SaaS subscription quota check
     * ("max N signatures per user"). Currently unused on purpose.
     */
    long countByOwnerUsernameAndActiveTrue(String ownerUsername);

    /** Every storage key a signature row references, active or not (read by the storage orphan report). */
    @Query("SELECT s.storageKey FROM Signature s WHERE s.storageKey IS NOT NULL")
    List<String> findAllStorageKeys();

    /**
     * Clears the default flag on every active signature owned by the
     * user, except {@code excludeId}. Pass null to clear all of them
     * (used just before setting a new default).
     *
     * clearAutomatically = true is required: this is a bulk JPQL
     * UPDATE, which writes directly to the database and bypasses
     * Hibernate's first-level (session) cache. Without clearing, an
     * immediately-following findById() on the same entity would
     * return the stale pre-update instance.
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Signature s SET s.defaultSignature = false " +
            "WHERE s.ownerUsername = :owner AND s.defaultSignature = true " +
            "AND (:excludeId IS NULL OR s.id <> :excludeId)")
    int clearOtherDefaults(@Param("owner") String owner, @Param("excludeId") UUID excludeId);
}