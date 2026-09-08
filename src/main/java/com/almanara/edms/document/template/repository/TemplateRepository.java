package com.almanara.edms.document.template.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.template.entity.Template;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface TemplateRepository extends BaseRepository<Template, UUID> {

    Optional<Template> findByDocumentTypeIdAndFormat(UUID documentTypeId, String format);

    boolean existsByDocumentTypeIdAndFormat(UUID documentTypeId, String format);

    @Query("SELECT CASE WHEN COUNT(tv) > 0 THEN true ELSE false END " +
            "FROM TemplateVersion tv WHERE tv.template.id = :templateId AND tv.status = 'PUBLISHED'")
    boolean hasPublishedVersions(@Param("templateId") UUID templateId);
}