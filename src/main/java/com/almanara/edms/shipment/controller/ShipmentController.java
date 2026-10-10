package com.almanara.edms.shipment.controller;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.web.AbstractCrudController;
import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.dto.ShipmentResponse;
import com.almanara.edms.shipment.service.ShipmentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import com.almanara.edms.document.generated.ShipmentDocumentLink;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/shipments")
@RequiredArgsConstructor
public class ShipmentController extends AbstractCrudController<UUID, ShipmentResponse, ShipmentRequest> {

    private final ShipmentService service;

    @Override
    protected ShipmentService service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<PageResponse<ShipmentResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<ShipmentResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('SHIPMENT_CREATE') and (#request.documentIds() == null or #request.documentIds().isEmpty()"
            + " or (hasAuthority('DOCUMENT_UPDATE') and hasAuthority('SHIPMENT_READ')))")
    public ResponseEntity<ShipmentResponse> create(@Valid @RequestBody ShipmentRequest request) {
        return request.documentIds() == null ? super.create(request)
                : ShipmentDocumentLink.conflictOnConcurrentChange(() -> super.create(request));
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE') and (#request.documentIds() == null"
            + " or (hasAuthority('DOCUMENT_UPDATE') and hasAuthority('SHIPMENT_READ')))")
    public ResponseEntity<ShipmentResponse> update(@PathVariable UUID id, @Valid @RequestBody ShipmentRequest request) {
        return request.documentIds() == null ? super.update(id, request)
                : ShipmentDocumentLink.conflictOnConcurrentChange(() -> super.update(id, request));
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPMENT_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('SHIPMENT_VIEW_DELETED')")
    public ResponseEntity<PageResponse<ShipmentResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('SHIPMENT_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE')")
    public ResponseEntity<ShipmentResponse> changeStatus(@PathVariable UUID id, @RequestParam String status) {
        return ResponseEntity.ok(service.changeStatus(id, status));
    }

    @PostMapping("/{id}/documents/{documentId}")
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE') and hasAuthority('DOCUMENT_UPDATE') and hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<Void> addDocument(@PathVariable UUID id, @PathVariable UUID documentId) {
        ShipmentDocumentLink.conflictOnConcurrentChange(() -> {
            service.addDocument(id, documentId);
            return null;
        });
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/{id}/documents/{documentId}")
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE') and hasAuthority('DOCUMENT_UPDATE') and hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<Void> removeDocument(@PathVariable UUID id, @PathVariable UUID documentId) {
        ShipmentDocumentLink.conflictOnConcurrentChange(() -> {
            service.removeDocument(id, documentId);
            return null;
        });
        return ResponseEntity.ok().build();
    }
}