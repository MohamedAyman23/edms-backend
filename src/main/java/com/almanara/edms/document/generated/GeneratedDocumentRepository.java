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
}