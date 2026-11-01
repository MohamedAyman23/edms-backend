package com.almanara.edms.document.generated;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GenerationStatus;

public interface GeneratedDocumentRepository extends BaseRepository<GeneratedDocument, UUID> {

        // ========== EAGER FETCH INCLUDING TEMPLATE VERSION ==========

        @Override
        @EntityGraph(attributePaths = { "documentType", "templateVersion", "templateVersion.template" })
        Optional<GeneratedDocument> findById(UUID id);

        @Override
        @EntityGraph(attributePaths = { "documentType", "templateVersion", "templateVersion.template" })
        Page<GeneratedDocument> findAll(Specification<GeneratedDocument> spec, Pageable pageable);

        @EntityGraph(attributePaths = { "documentType", "templateVersion", "templateVersion.template" })
        Optional<GeneratedDocument> findByDocumentNumber(String documentNumber);

        /** The active documents linked to a shipment (the derived side of {@code generated_documents.shipment_id}). */
        List<GeneratedDocument> findByShipmentIdAndActiveTrue(UUID shipmentId);

        /**
         * The active documents of one type linked to a shipment whose status is not {@code status} (spec 011 DUP:
         * callers pass CANCELLED). Bounded by the V21 shipment index and the V2 document-type index.
         */
        List<GeneratedDocument> findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(UUID shipmentId,
                        UUID documentTypeId, GeneratedDocument.DocumentStatus status);

        /**
         * The FAILED, unsynced, bulk-generated, active documents linked to a shipment, with their type, ordered by type
         * code and then id (spec 011 RETRY-ALL). One query for the whole shipment; callers pass a page to bound it.
         * A candidate blocked by a live sibling of its type (active, neither {@code status} nor {@code cancelled}:
         * the DUP blocking set) is left out, so blocked documents never take a place in the page (decision D-D).
         */
        @Query("""
                        SELECT d FROM GeneratedDocument d JOIN FETCH d.documentType t
                        WHERE d.shipment.id = :shipmentId AND d.active = true AND d.status = :status
                          AND d.bulkGenerated = true AND d.synced = false
                          AND NOT EXISTS (SELECT s.id FROM GeneratedDocument s
                                          WHERE s.shipment.id = :shipmentId AND s.documentType = d.documentType
                                            AND s.active = true AND s.status <> :status AND s.status <> :cancelled)
                        ORDER BY t.code ASC, d.id ASC
                        """)
        List<GeneratedDocument> findRetryFailedCandidates(@Param("shipmentId") UUID shipmentId,
                        @Param("status") GeneratedDocument.DocumentStatus status,
                        @Param("cancelled") GeneratedDocument.DocumentStatus cancelled, Pageable pageable);

        /** Every storage key a document row references, active or not (read by the storage orphan report). */
        @Query("SELECT gd.storageKey FROM GeneratedDocument gd WHERE gd.storageKey IS NOT NULL")
        List<String> findAllStorageKeys();

        // ========== EXISTENCE CHECK ==========

        boolean existsByDocumentNumber(String documentNumber);

        // ========== QUERY METHODS (simple, no graph needed) ==========

        @Query("SELECT gd FROM GeneratedDocument gd WHERE gd.status = :status AND gd.active = true")
        List<GeneratedDocument> findByStatus(@Param("status") GeneratedDocument.DocumentStatus status);

        @Query("SELECT gd FROM GeneratedDocument gd WHERE gd.documentType.id = :documentTypeId AND gd.active = true")
        List<GeneratedDocument> findByDocumentTypeId(@Param("documentTypeId") UUID documentTypeId);

        // ========== BULK UPDATES ==========

        @Modifying
        @Query("UPDATE GeneratedDocument gd SET gd.status = :status WHERE gd.id = :id")
        int updateStatus(@Param("id") UUID id, @Param("status") GeneratedDocument.DocumentStatus status);

        @Modifying
        @Query("UPDATE GeneratedDocument gd SET gd.status = :newStatus " +
                        "WHERE gd.status = :oldStatus AND gd.createdAt < :cutoffDate AND gd.active = true")
        int archiveOldDocuments(@Param("oldStatus") GeneratedDocument.DocumentStatus oldStatus,
                        @Param("newStatus") GeneratedDocument.DocumentStatus newStatus,
                        @Param("cutoffDate") Instant cutoffDate);

        // ========== GENERATION STATUS TRACKING ==========

        @Modifying
        @Query("UPDATE GeneratedDocument gd SET gd.generationStatus = :status WHERE gd.id = :id")
        int updateGenerationStatus(@Param("id") UUID id, @Param("status") GenerationStatus status);

        @Modifying
        @Query("UPDATE GeneratedDocument gd SET gd.generationStatus = :status, gd.generationError = null WHERE gd.id = :id")
        int markGenerationSucceeded(@Param("id") UUID id, @Param("status") GenerationStatus status);

        @Modifying
        @Query("UPDATE GeneratedDocument gd SET gd.generationStatus = :status, gd.generationError = :error, " +
                        "gd.generationAttempts = gd.generationAttempts + 1 WHERE gd.id = :id")
        int markGenerationFailed(@Param("id") UUID id, @Param("status") GenerationStatus status,
                        @Param("error") String error);

        // ========== RECOVERY QUERY ==========

        @Query("SELECT gd FROM GeneratedDocument gd WHERE gd.generationStatus IN (:statuses) AND gd.updatedAt < :cutoff")
        List<GeneratedDocument> findStuckGenerations(@Param("statuses") List<GenerationStatus> statuses,
                        @Param("cutoff") Instant cutoff);

    /**
     * Sets {@code lock_timeout} and {@code statement_timeout} for the rest of the current transaction only
     * ({@code set_config(..., true)}, i.e. {@code SET LOCAL}); values such as {@code "5000ms"}. Used by bulk items.
     */
    @Query(value = "SELECT set_config('lock_timeout', :lockTimeout, true) || ' ' "
            + "|| set_config('statement_timeout', :statementTimeout, true)", nativeQuery = true)
    String setLocalTimeouts(@Param("lockTimeout") String lockTimeout, @Param("statementTimeout") String statementTimeout);
}
