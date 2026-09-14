package com.almanara.edms.document.signature.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.signature.entity.Signature;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SignatureRepository extends BaseRepository<Signature, UUID> {

    List<Signature> findByOwnerUsernameAndActiveTrueOrderByCreatedAtDesc(String ownerUsername);

    Optional<Signature> findByIdAndOwnerUsernameAndActiveTrue(UUID id, String ownerUsername);

    Optional<Signature> findByOwnerUsernameAndDefaultSignatureTrueAndActiveTrue(String ownerUsername);

    long countByOwnerUsernameAndActiveTrue(String ownerUsername);

    /**
     * Clears the default flag on every active signature owned by the user,
     * except {@code excludeId}. Pass null to clear all of them (used just
     * before setting a new default).
     *
     * clearAutomatically = true is required: this is a bulk JPQL UPDATE,
     * which writes directly to the database and bypasses Hibernate's
     * first-level (session) cache. Without clearing, an immediately-following
     * findById() on the same entity would return the stale pre-update
     * instance.
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Signature s SET s.defaultSignature = false " +
            "WHERE s.ownerUsername = :owner AND s.defaultSignature = true " +
            "AND (:excludeId IS NULL OR s.id <> :excludeId)")
    int clearOtherDefaults(@Param("owner") String owner, @Param("excludeId") UUID excludeId);
}