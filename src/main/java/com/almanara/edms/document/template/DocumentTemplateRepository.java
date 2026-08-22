package com.almanara.edms.document.template;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.template.entity.DocumentTemplate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface DocumentTemplateRepository extends BaseRepository<DocumentTemplate, UUID> {

  // ---------- Eager fetching for N+1 prevention ----------
  @Override
  @EntityGraph(attributePaths = "documentType")
  Optional<DocumentTemplate> findById(UUID id);

  @EntityGraph(attributePaths = "documentType")
  Optional<DocumentTemplate> findByName(String name);

  @EntityGraph(attributePaths = "documentType")
  Optional<DocumentTemplate> findByDocumentTypeCode(String documentTypeCode);

  @Override
  @EntityGraph(attributePaths = "documentType")
  Page<DocumentTemplate> findAll(Pageable pageable);

  @Override
  @EntityGraph(attributePaths = "documentType")
  Page<DocumentTemplate> findAll(Specification<DocumentTemplate> spec, Pageable pageable);

  // ---------- Uniqueness checks (no association fetch, efficient) ----------
  @Query("""
      SELECT CASE WHEN COUNT(dt) > 0 THEN true ELSE false END
      FROM DocumentTemplate dt
      WHERE dt.name = :name
        AND dt.documentType.id = :documentTypeId
        AND dt.active = true
      """)
  boolean existsActiveByNameAndDocumentType(
      @Param("name") String name,
      @Param("documentTypeId") UUID documentTypeId);

  @Query("""
      SELECT CASE WHEN COUNT(dt) > 0 THEN true ELSE false END
      FROM DocumentTemplate dt
      WHERE dt.name = :name
        AND dt.documentType.id = :documentTypeId
        AND dt.id <> :templateId
        AND dt.active = true
      """)
  boolean existsActiveByNameAndDocumentTypeExcludingId(
      @Param("name") String name,
      @Param("documentTypeId") UUID documentTypeId,
      @Param("templateId") UUID templateId);
}