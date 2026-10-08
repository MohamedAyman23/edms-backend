package com.almanara.edms.document.template.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.template.entity.TemplateVersion;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TemplateVersionRepository extends BaseRepository<TemplateVersion, UUID> {

    boolean existsByTemplateId(UUID templateId);

    @Query("SELECT MAX(tv.versionNumber) FROM TemplateVersion tv WHERE tv.template.id = :templateId")
    Optional<Integer> findMaxVersionNumber(@Param("templateId") UUID templateId);

    @Query("SELECT tv FROM TemplateVersion tv WHERE tv.template.id = :templateId ORDER BY tv.versionNumber DESC")
    List<TemplateVersion> findByTemplateIdOrderByVersionDesc(@Param("templateId") UUID templateId);

    @Query("""
        SELECT tv FROM TemplateVersion tv
        WHERE tv.template.documentType.id = :documentTypeId
          AND tv.template.format = :format
          AND tv.status = 'PUBLISHED'
        ORDER BY tv.versionNumber DESC
        LIMIT 1
    """)
    Optional<TemplateVersion> findLatestPublishedVersionByDocumentTypeAndFormat(
        @Param("documentTypeId") UUID documentTypeId,
        @Param("format") String format);
}