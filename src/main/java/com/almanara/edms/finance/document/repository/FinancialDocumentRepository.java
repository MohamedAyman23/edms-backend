package com.almanara.edms.finance.document.repository;

import java.util.Optional;
import java.util.UUID;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.finance.document.entity.FinancialDocument;

public interface FinancialDocumentRepository extends BaseRepository<FinancialDocument, UUID> {

    /**
     * Lookup by the underlying generated document. Used by the
     * recorder to be idempotent — if a financial row already
     * exists for a document, we don't create a second one.
     */
    Optional<FinancialDocument> findByDocumentId(UUID documentId);

    boolean existsByDocumentId(UUID documentId);
}