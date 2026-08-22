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

        // ---------- Eager fetching for N+1 prevention ----------
        // GeneratedDocumentMapper.toResponse() reads documentType.code and
        // .name on every row, which would otherwise lazy-load one extra
        // query per row on every list/get call. Same fix already applied
        // in DocumentTemplateRepository.

        @Override
        @EntityGraph(attributePaths = "documentType")
        Optional<GeneratedDocument> findById(UUID id);

        @Override
        @EntityGraph(attributePaths = "documentType")
        Page<GeneratedDocument> findAll(Specification<GeneratedDocument> spec, Pageable pageable);

        @EntityGraph(attributePaths = "documentType")
        Optional<GeneratedDocument> findByDocumentNumber(String documentNumber);

        boolean existsByDocumentNumber(String documentNumber);

        // Consistent with findByDocumentTypeId/hasGeneratedDocuments below:
        // both explicitly filter active = true. The previous derived method
        // (List<GeneratedDocument> findByStatus(...)) had no such filter, so
        // it could return soft-deleted rows to anything calling it —
        // inconsistent with the rest of this module's soft-delete convention.
        @Query("SELECT gd FROM GeneratedDocument gd WHERE gd.status = :status AND gd.active = true")
        List<GeneratedDocument> findByStatus(@Param("status") GeneratedDocument.DocumentStatus status);

        @Query("SELECT gd FROM GeneratedDocument gd WHERE gd.documentType.id = :documentTypeId AND gd.active = true")
        List<GeneratedDocument> findByDocumentTypeId(@Param("documentTypeId") UUID documentTypeId);

        @Modifying
        @Query("UPDATE GeneratedDocument gd SET gd.status = :status WHERE gd.id = :id")
        int updateStatus(@Param("id") UUID id, @Param("status") GeneratedDocument.DocumentStatus status);

        @Modifying
        @Query("UPDATE GeneratedDocument gd SET gd.status = :newStatus " +
                        "WHERE gd.status = :oldStatus AND gd.createdAt < :cutoffDate AND gd.active = true")
        int archiveOldDocuments(@Param("oldStatus") GeneratedDocument.DocumentStatus oldStatus,
                        @Param("newStatus") GeneratedDocument.DocumentStatus newStatus,
                        @Param("cutoffDate") Instant cutoffDate);

        // ==================== ASYNC GENERATION TRACKING ====================
        // All three are single-column atomic updates so the listener never
        // needs to load+save the full entity just to flip generation state —
        // avoids clobbering concurrent unrelated field changes and keeps the
        // hot path (message processing) cheap.

        @Modifying
        @Query("UPDATE GeneratedDocument gd SET gd.generationStatus = :status WHERE gd.id = :id")
        int updateGenerationStatus(@Param("id") UUID id, @Param("status") GenerationStatus status);

        @Modifying
        @Query("UPDATE GeneratedDocument gd SET gd.generationStatus = :status, gd.generationError = null " +
                        "WHERE gd.id = :id")
        int markGenerationSucceeded(@Param("id") UUID id, @Param("status") GenerationStatus status);

        @Modifying
        @Query("UPDATE GeneratedDocument gd SET gd.generationStatus = :status, gd.generationError = :error, " +
                        "gd.generationAttempts = gd.generationAttempts + 1 WHERE gd.id = :id")
        int markGenerationFailed(@Param("id") UUID id, @Param("status") GenerationStatus status,
                        @Param("error") String error);

        /**
         * For a future reconciliation job: documents stuck in QUEUED/GENERATING
         * past a sane timeout (worker crashed mid-flight, message lost before
         * reaching a DLX). Not wired to a scheduler yet — see README.
         */
        @Query("SELECT gd FROM GeneratedDocument gd WHERE gd.generationStatus IN (:statuses) AND gd.updatedAt < :cutoff")
        List<GeneratedDocument> findStuckGenerations(@Param("statuses") List<GenerationStatus> statuses,
                        @Param("cutoff") Instant cutoff);
}