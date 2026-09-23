package com.almanara.edms.finance.document.controller;

import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.finance.document.dto.FinancialDocumentResponse;
import com.almanara.edms.finance.document.service.FinancialDocumentService;

import lombok.RequiredArgsConstructor;

/**
 * Read-only financial documents API.
 *
 * No POST/PUT/DELETE — financial rows are created by the generation
 * pipeline and never edited through HTTP. Editing amounts would
 * defeat the FX snapshot the row holds.
 */
@RestController
@RequestMapping("/api/v1/financial-documents")
@RequiredArgsConstructor
public class FinancialDocumentController {

    private final FinancialDocumentService service;

    @GetMapping
    @PreAuthorize("hasAuthority('FINANCIAL_DOCUMENT_READ')")
    public ResponseEntity<PageResponse<FinancialDocumentResponse>> list(
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(service.findAll(pageable));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('FINANCIAL_DOCUMENT_READ')")
    public ResponseEntity<FinancialDocumentResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(service.getById(id));
    }

    @GetMapping("/by-document/{documentId}")
    @PreAuthorize("hasAuthority('FINANCIAL_DOCUMENT_READ')")
    public ResponseEntity<FinancialDocumentResponse> getByDocumentId(
            @PathVariable UUID documentId) {
        return ResponseEntity.ok(service.getByDocumentId(documentId));
    }
}