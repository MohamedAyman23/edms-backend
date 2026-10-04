package com.almanara.edms.document.generated;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.web.AbstractCrudController;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/documents")
@RequiredArgsConstructor
public class GeneratedDocumentController
        extends AbstractCrudController<UUID, GeneratedDocumentResponse, GeneratedDocumentRequest> {

    private final GeneratedDocumentService service;
    private final FileStorageService fileStorageService;
    private final DocumentDataAccess dataAccess;

    /** Longest lifetime a presigned download URL may be given: a URL stays usable after its access is revoked. */
    @Value("${app.document.presigned-url.max-seconds:3600}")
    private long maxPresignedUrlSeconds = 3600;

    @Override
    protected GeneratedDocumentService service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('DOCUMENT_READ')")
    public ResponseEntity<PageResponse<GeneratedDocumentResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_READ')")
    public ResponseEntity<GeneratedDocumentResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('DOCUMENT_CREATE')")
    public ResponseEntity<GeneratedDocumentResponse> create(@Valid @RequestBody GeneratedDocumentRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_UPDATE')")
    public ResponseEntity<GeneratedDocumentResponse> update(@PathVariable UUID id,
            @Valid @RequestBody GeneratedDocumentRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @GetMapping("/{id}/download")
    @PreAuthorize("hasAuthority('DOCUMENT_DOWNLOAD')")
    public ResponseEntity<Resource> download(@PathVariable UUID id) {
        GeneratedDocumentResponse docResponse = service().findById(id);
        dataAccess.requireDocumentDataReadable(id); // the file is derived from its selected data
        requireFileGenerated(docResponse);
        FileDownloadResponse file = fileStorageService.downloadFile(GeneratedDocumentStorageKeys.require(docResponse.storageKey()));
        ByteArrayResource resource = new ByteArrayResource(file.content());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.fileName() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")// prevent caching of sensitive documents
                .contentType(MediaType.parseMediaType(file.contentType()))
                .contentLength(file.size())
                .body(resource);
    }

    @GetMapping("/{id}/presigned-url")
    @PreAuthorize("hasAuthority('DOCUMENT_DOWNLOAD')")
    public ResponseEntity<String> getPresignedUrl(@PathVariable UUID id,
            @RequestParam(defaultValue = "300") long expirySeconds) {
        if (expirySeconds < 1 || expirySeconds > maxPresignedUrlSeconds) {
            throw new IllegalArgumentException("expirySeconds must be between 1 and " + maxPresignedUrlSeconds);
        }
        GeneratedDocumentResponse docResponse = service().findById(id);
        dataAccess.requireDocumentDataReadable(id);
        requireFileGenerated(docResponse);
        String url = fileStorageService.generatePresignedUrl(GeneratedDocumentStorageKeys.require(docResponse.storageKey()),
                Duration.ofSeconds(expirySeconds));
        return ResponseEntity.ok(url);
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('DOCUMENT_UPDATE')")
    public ResponseEntity<GeneratedDocumentResponse> changeStatus(@PathVariable UUID id, @RequestParam String status) {
        return ResponseEntity.ok(service.changeStatus(id, status));
    }

    @PostMapping("/{id}/regenerate")
    @PreAuthorize("hasAuthority('DOCUMENT_GENERATE')")
    public ResponseEntity<GeneratedDocumentResponse> regenerate(@PathVariable UUID id,
            @RequestParam("file") MultipartFile file) throws IOException {
        dataAccess.requireDocumentDataReadable(id); // replacing content needs reading what it is derived from
        return ResponseEntity
                .ok(service.regenerate(id, file.getBytes(), file.getOriginalFilename(), file.getContentType()));
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('DOCUMENT_VIEW_DELETED')")
    public ResponseEntity<PageResponse<GeneratedDocumentResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('DOCUMENT_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }

    private void requireFileGenerated(GeneratedDocumentResponse docResponse) {
        if (docResponse.fileSize() == null) {
            throw new IllegalStateException("Document has not been generated yet: " + docResponse.id());
        }
    }
}