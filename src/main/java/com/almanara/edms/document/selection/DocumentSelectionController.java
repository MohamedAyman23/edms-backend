package com.almanara.edms.document.selection;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.web.AbstractCrudController;
import com.almanara.edms.document.selection.dto.DocumentSelectionRequest;
import com.almanara.edms.document.selection.dto.DocumentSelectionResponse;
import com.almanara.edms.document.selection.dto.DocumentSelectionsByDocumentResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/document-selections")
@RequiredArgsConstructor
public class DocumentSelectionController
        extends AbstractCrudController<UUID, DocumentSelectionResponse, DocumentSelectionRequest> {

    private final DocumentSelectionService service;

    @Override
    protected DocumentSelectionService service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('DOCUMENT_READ')")
    public ResponseEntity<PageResponse<DocumentSelectionResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_READ')")
    public ResponseEntity<DocumentSelectionResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('DOCUMENT_CREATE')")
    public ResponseEntity<DocumentSelectionResponse> create(@Valid @RequestBody DocumentSelectionRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_UPDATE')")
    public ResponseEntity<DocumentSelectionResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody DocumentSelectionRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('DOCUMENT_SELECTION_VIEW_DELETED')")
    public ResponseEntity<PageResponse<DocumentSelectionResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('DOCUMENT_SELECTION_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }

    @GetMapping("/by-document/{documentId}")
    @PreAuthorize("hasAuthority('DOCUMENT_READ')")
    public ResponseEntity<DocumentSelectionsByDocumentResponse> getSelectionsByDocument(
            @PathVariable UUID documentId) {
        return ResponseEntity.ok(service.getSelectionsByDocumentId(documentId));
    }

    @DeleteMapping("/by-document/{documentId}")
    @PreAuthorize("hasAuthority('DOCUMENT_DELETE')")
    public ResponseEntity<Void> deleteSelectionsByDocument(@PathVariable UUID documentId) {
        service.deleteSelectionsByDocumentId(documentId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/by-document/{documentId}")
    @PreAuthorize("hasAuthority('DOCUMENT_UPDATE')")
    public ResponseEntity<List<DocumentSelectionResponse>> saveSelections(
            @PathVariable UUID documentId,
            @Valid @RequestBody List<DocumentSelectionRequest> requests) {
        return ResponseEntity.ok(service.saveSelections(documentId, requests));
    }
}