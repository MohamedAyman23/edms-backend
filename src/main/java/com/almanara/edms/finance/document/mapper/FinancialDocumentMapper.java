package com.almanara.edms.finance.document.mapper;

import com.almanara.edms.finance.document.dto.FinancialDocumentResponse;
import com.almanara.edms.finance.document.entity.FinancialDocument;

import org.mapstruct.Mapper;

/**
 * Read-only mapper. Rows are never created from a request DTO —
 * the generation pipeline writes them, and there is no
 * user-facing create/update endpoint.
 */
@Mapper(componentModel = "spring")
public interface FinancialDocumentMapper {
    FinancialDocumentResponse toResponse(FinancialDocument entity);
}