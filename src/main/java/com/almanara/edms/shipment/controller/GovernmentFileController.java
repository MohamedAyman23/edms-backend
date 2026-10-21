package com.almanara.edms.shipment.controller;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.shipment.dto.GovernmentFileRequest;
import com.almanara.edms.shipment.dto.GovernmentFileResponse;
import com.almanara.edms.shipment.entity.GovernmentFile;
import com.almanara.edms.shipment.service.GovernmentFileService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/**
 * Every route passes {@code shipmentId} on: a file is reached only through its own shipment, and another shipment's
 * file answers 404 like an unknown one (E2E-F13). The routes and permissions are those of the former
 * {@code AbstractCrudController} subclass; it is not extended because its {@code /{id}} handlers cannot take the
 * shipment.
 */
@RestController
@RequestMapping("/api/v1/shipments/{shipmentId}/government-files")
@RequiredArgsConstructor
public class GovernmentFileController {

    private final GovernmentFileService service;

    // ---- JSON create is refused: files are created by upload (E2E-F8) ----
    @PostMapping("/create")
    @PreAuthorize("hasAuthority('SHIPMENT_CREATE')")
    public ResponseEntity<GovernmentFileResponse> create(@PathVariable UUID shipmentId,
            @Valid @RequestBody GovernmentFileRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request));
    }

    // ---- Generic list of the shipment's files ----
    @GetMapping
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<PageResponse<GovernmentFileResponse>> list(
            @PathVariable UUID shipmentId,
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(service.findAll(shipmentId, filter, search, pageable));
    }

    // ---- Filtered, paginated list with shipmentId ----
    @GetMapping("/filtered")
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<Page<GovernmentFileResponse>> listFiltered(
            @PathVariable UUID shipmentId,
            @RequestParam(required = false) GovernmentFile.FileType fileType,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(service.listFiles(shipmentId, fileType, search, pageable));
    }

    // ---- Upload ----
    @PostMapping
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE')")
    public ResponseEntity<GovernmentFileResponse> uploadFile(
            @PathVariable UUID shipmentId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String description) throws IOException {
        return ResponseEntity.ok(service.uploadFile(shipmentId, file, description));
    }

    // ---- Download ----
    @GetMapping("/{fileId}/download")
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<byte[]> downloadFile(@PathVariable UUID shipmentId, @PathVariable UUID fileId) {
        byte[] content = service.downloadFile(shipmentId, fileId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"file\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(content);
    }

    // ---- CRUD endpoints, scoped to the shipment ----
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<GovernmentFileResponse> getById(@PathVariable UUID shipmentId, @PathVariable UUID id) {
        return ResponseEntity.ok(service.findById(shipmentId, id));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE')")
    public ResponseEntity<GovernmentFileResponse> update(@PathVariable UUID shipmentId, @PathVariable UUID id,
            @Valid @RequestBody GovernmentFileRequest request) {
        return ResponseEntity.ok(service.update(shipmentId, id, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPMENT_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID shipmentId, @PathVariable UUID id) {
        service.delete(shipmentId, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('SHIPMENT_VIEW_DELETED')")
    public ResponseEntity<PageResponse<GovernmentFileResponse>> listDeleted(
            @PathVariable UUID shipmentId,
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(service.findAllDeleted(shipmentId, filter, search, pageable));
    }

    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('SHIPMENT_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID shipmentId, @PathVariable UUID id) {
        service.purge(shipmentId, id);
        return ResponseEntity.noContent().build();
    }
}
