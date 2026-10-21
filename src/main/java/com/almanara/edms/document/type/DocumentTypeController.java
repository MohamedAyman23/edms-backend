package com.almanara.edms.document.type;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.web.AbstractCrudController;
import com.almanara.edms.document.type.dto.DocumentTypeRequest;
import com.almanara.edms.document.type.dto.DocumentTypeResponse;
import com.almanara.edms.document.type.dto.ShipmentDefaultView;
import com.almanara.edms.document.type.dto.ShipmentDefaultsRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/document-types")
@RequiredArgsConstructor
public class DocumentTypeController extends AbstractCrudController<UUID, DocumentTypeResponse, DocumentTypeRequest> {

    private final DocumentTypeService service;
    private final ShipmentDefaultsService shipmentDefaults;

    @Override
    protected DocumentTypeService service() {
        return service;
    }

    /**
     * Spec 011 DEF. Full readiness (reason, published formats) only for a holder of {@code DOCUMENT_TYPE_READ};
     * a caller with just {@code DOCUMENT_GENERATE} gets id, code, name and ready.
     */
    @GetMapping("/shipment-defaults")
    @PreAuthorize("hasAnyAuthority('DOCUMENT_TYPE_READ', 'DOCUMENT_GENERATE')")
    public ResponseEntity<List<ShipmentDefaultView>> shipmentDefaults(Authentication authentication) {
        return ResponseEntity.ok(shipmentDefaults.list(canReadDocumentTypes(authentication)));
    }

    @PutMapping("/shipment-defaults")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_UPDATE')")
    public ResponseEntity<List<ShipmentDefaultView>> replaceShipmentDefaults(
            @Valid @RequestBody ShipmentDefaultsRequest request, Authentication authentication) {
        return ResponseEntity.ok(
                shipmentDefaults.replace(request.documentTypeIds(), canReadDocumentTypes(authentication)));
    }

    private static boolean canReadDocumentTypes(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> "DOCUMENT_TYPE_READ".equals(authority.getAuthority()));
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_READ')")
    public ResponseEntity<PageResponse<DocumentTypeResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_READ')")
    public ResponseEntity<DocumentTypeResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_CREATE')")
    public ResponseEntity<DocumentTypeResponse> create(@Valid @RequestBody DocumentTypeRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_UPDATE')")
    public ResponseEntity<DocumentTypeResponse> update(@PathVariable UUID id,
            @Valid @RequestBody DocumentTypeRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_VIEW_DELETED')")
    public ResponseEntity<PageResponse<DocumentTypeResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}