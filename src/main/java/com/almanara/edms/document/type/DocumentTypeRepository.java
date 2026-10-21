package com.almanara.edms.document.type;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DocumentTypeRepository extends BaseRepository<DocumentType, UUID> {

        // The default template is lazy; bulk generation (spec 011) reads it from the detached types this returns,
        // outside any session, so it is loaded with them.
        @Override
        @EntityGraph(attributePaths = "defaultTemplate")
        List<DocumentType> findAllById(Iterable<UUID> ids);

        Optional<DocumentType> findByCode(String code);

        boolean existsByCode(String code);

        // The shipment default set (spec 011 DEF) whatever the active state, so a later-deactivated default stays visible.
        List<DocumentType> findByShipmentDefaultTrueOrderByCodeAsc();

        // Transaction-scoped advisory lock (released at commit or rollback) that serialises replacing the shipment
        // default set (spec 011 DEF). MANDATORY: outside a transaction the lock would be released at once.
        @Transactional(propagation = Propagation.MANDATORY)
        @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(:key)) t", nativeQuery = true)
        int lockShipmentDefaults(@Param("key") long key);

        // Issued numbers block deletion even when the configuration is soft-deleted: purging the type would cascade
        // to the configuration and lose its counter. "Issued" as in NumberingConfigurationRepository.hasIssuedNumbers.
        @Query(value = "SELECT EXISTS (SELECT 1 FROM numbering_configurations WHERE document_type_id = :documentTypeId " +
                        "AND (current_sequence > 0 OR current_period IS NOT NULL))", nativeQuery = true)
        boolean hasNumberingConfiguration(@Param("documentTypeId") UUID documentTypeId);

        @Query("SELECT CASE WHEN COUNT(dt) > 0 THEN true ELSE false END " +
                        "FROM DocumentTemplate dt WHERE dt.documentType.id = :documentTypeId AND dt.active = true")
        boolean hasDocumentTemplates(@Param("documentTypeId") UUID documentTypeId);

        @Query("SELECT CASE WHEN COUNT(gd) > 0 THEN true ELSE false END " +
                        "FROM GeneratedDocument gd WHERE gd.documentType.id = :documentTypeId AND gd.active = true")
        boolean hasGeneratedDocuments(@Param("documentTypeId") UUID documentTypeId);
}