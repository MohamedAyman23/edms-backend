package com.almanara.edms.document.type;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface DocumentTypeRepository extends BaseRepository<DocumentType, UUID> {

        Optional<DocumentType> findByCode(String code);

        boolean existsByCode(String code);

        @Query("SELECT CASE WHEN COUNT(nc) > 0 THEN true ELSE false END " +
                        "FROM NumberingConfiguration nc WHERE nc.documentType.id = :documentTypeId AND nc.active = true " +
                        "AND nc.currentSequence > 0")
        boolean hasNumberingConfiguration(@Param("documentTypeId") UUID documentTypeId);

        @Query("SELECT CASE WHEN COUNT(dt) > 0 THEN true ELSE false END " +
                        "FROM DocumentTemplate dt WHERE dt.documentType.id = :documentTypeId AND dt.active = true")
        boolean hasDocumentTemplates(@Param("documentTypeId") UUID documentTypeId);

        @Query("SELECT CASE WHEN COUNT(gd) > 0 THEN true ELSE false END " +
                        "FROM GeneratedDocument gd WHERE gd.documentType.id = :documentTypeId AND gd.active = true")
        boolean hasGeneratedDocuments(@Param("documentTypeId") UUID documentTypeId);
}