package com.almanara.edms.shipment.controller;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.web.AbstractCrudController;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/shipments/{shipmentId}/government-files")
@RequiredArgsConstructor
public class GovernmentFileController extends AbstractCrudController<UUID, GovernmentFileResponse, GovernmentFileRequest> {

    private final GovernmentFileService service;

    @Override
    protected GovernmentFileService service() { return service; }

    // ---- Override create to map to a different path to avoid conflict with uploadFile ----
    @Override
    @PostMapping("/create")
    @PreAuthorize("hasAuthority('SHIPMENT_CREATE')")
    public ResponseEntity<GovernmentFileResponse> create(@Valid @RequestBody GovernmentFileRequest request) {
        return super.create(request);
    }

    // ---- Generic list (uses base class) ----
    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<PageResponse<GovernmentFileResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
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
        byte[] content = service.downloadFile(fileId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"file\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(content);
    }

    // ---- CRUD endpoints from base class ----
    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<GovernmentFileResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE')")
    public ResponseEntity<GovernmentFileResponse> update(@PathVariable UUID id, @Valid @RequestBody GovernmentFileRequest request) {
        return super.update(id, request);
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
    public ResponseEntity<PageResponse<GovernmentFileResponse>> listDeleted(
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
}