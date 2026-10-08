package com.almanara.edms.document.selection;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface DocumentSelectionRepository extends BaseRepository<DocumentSelection, UUID> {

  /**
   * Every selection of a document, soft-deleted ones included: what a file generated before a selection was deleted
   * may still contain. For deciding who may read a document's data; new work uses
   * {@link #findByGeneratedDocumentIdAndActiveTrue}.
   */
  List<DocumentSelection> findByGeneratedDocumentId(UUID generatedDocumentId);

  /** The document's current selections: what a generation, its validation and its financial record read. */
  List<DocumentSelection> findByGeneratedDocumentIdAndActiveTrue(UUID generatedDocumentId);

  void deleteByGeneratedDocumentId(UUID generatedDocumentId);

  // ===== NEW: fast existence check for selections =====
  @Query("SELECT CASE WHEN COUNT(ds) > 0 THEN true ELSE false END " +
      "FROM DocumentSelection ds WHERE ds.generatedDocument.id = :documentId AND ds.active = true")
  boolean existsByGeneratedDocumentId(@Param("documentId") UUID documentId);

  /**
   * Checks if any active, non-completed document references the given entity.
   * Non-completed statuses are those NOT in the provided list.
   *
   * NOTE: completedStatuses must be non-empty — an empty list produces an
   * invalid "NOT IN ()" clause.
   *
   * @param tableName         The name of the table to check.
   * @param entityId          The ID of the entity to check.
   * @param completedStatuses List of statuses considered "completed".
   * @return true if any active, non-completed document references the entity;
   *         false otherwise
   */
  @Query(value = """
      SELECT CASE WHEN COUNT(*) > 0 THEN true ELSE false END
      FROM document_selections ds
      WHERE ds.table_name = :tableName
        AND ds.row_ids @> to_jsonb(CAST(:entityId AS text))
        AND EXISTS (
            SELECT 1 FROM generated_documents gd
            WHERE gd.id = ds.generated_document_id
              AND gd.is_active = true
              AND gd.status NOT IN (:completedStatuses)
        )
      """, nativeQuery = true)
  boolean existsInNonCompletedDocument(
      @Param("tableName") String tableName,
      @Param("entityId") UUID entityId,
      @Param("completedStatuses") List<String> completedStatuses);
}