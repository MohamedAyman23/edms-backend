package com.almanara.edms.document.signature.controller;

import java.util.UUID;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.document.signature.dto.CreateSignatureRequest;
import com.almanara.edms.document.signature.dto.SignatureResponse;
import com.almanara.edms.document.signature.dto.UpdateSignatureRequest;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Signature Manager.
 *
 * Endpoints:
 *   GET    /api/v1/signatures                paginated active list (owner-scoped)
 *   GET    /api/v1/signatures/deleted        paginated trash list (owner-scoped)
 *   GET    /api/v1/signatures/{id}/image     proxied PNG/JPEG bytes
 *   POST   /api/v1/signatures                multipart upload
 *                                             (both "Upload Image" and
 *                                             "Draw Signature" tabs use this)
 *   PUT    /api/v1/signatures/{id}           rename label
 *   PATCH  /api/v1/signatures/{id}/default   set as default
 *   DELETE /api/v1/signatures/{id}           soft delete
 *   DELETE /api/v1/signatures/{id}/purge     hard delete
 */
@RestController
@RequestMapping("/api/v1/signatures")
@RequiredArgsConstructor
@Validated
public class SignatureController {

    private final SignatureService service;
    private final FileStorageService fileStorageService;

    /**
     * Paginated active-signature listing for the authenticated user.
     *
     * The ?sort= query param is accepted but IGNORED — the service
     * forces a deterministic sort so the Redis cache key stays stable.
     * ?page= and ?size= are honoured (size capped at 100 by the
     * service).
     */
    @GetMapping
    @PreAuthorize("hasAuthority('SIGNATURE_READ')")
    public ResponseEntity<PageResponse<SignatureResponse>> listMine(
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(service.listMine(pageable));
    }

    /**
     * Paginated trash bin — the caller's own soft-deleted signatures.
     * Not an admin endpoint: each user manages only their own trash.
     * Requires SIGNATURE_VIEW_DELETED (granted to every role that can
     * create signatures — see V7).
     */
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('SIGNATURE_VIEW_DELETED')")
    public ResponseEntity<PageResponse<SignatureResponse>> listDeleted(
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(service.listDeleted(pageable));
    }

    /**
     * Streams the signature PNG/JPEG through the authenticated API.
     *
     * Why proxy and not a presigned URL:
     * - Signatures are personal data (a user's real signature). A signed
     *   URL is still a bearer token — anyone who captures it can fetch
     *   the image until it expires. Proxying keeps the R2 URL from ever
     *   leaving the server.
     * - Signatures are small (50-200 KB), so the bandwidth cost of
     *   proxying is trivial.
     * - The client never needs to know the R2 endpoint exists.
     * - Owner check happens in Java, so it's the same auth path as
     *   everything else — no separate signing key to manage.
     *
     * Works for both active signatures and the owner's own soft-deleted
     * ones (the trash UI needs to render thumbnails).
     */
    @GetMapping("/{id}/image")
    @PreAuthorize("hasAuthority('SIGNATURE_READ')")
    public ResponseEntity<Resource> getImage(@PathVariable UUID id) {
        var sig = service.getOwnedOrThrow(id); // enforces owner scoping
        FileDownloadResponse file = fileStorageService.downloadFile(sig.getStorageKey());

        String contentType = file.contentType() != null
                ? file.contentType()
                : "application/octet-stream";

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
                .contentType(MediaType.parseMediaType(contentType))
                .contentLength(file.size())
                .body(new ByteArrayResource(file.content()));
    }

    /**
     * Single creation endpoint — used by both UI tabs.
     *
     * Contract (multipart/form-data):
     *   label             (text, required)
     *   defaultSignature  (text, optional, "true"/"false", default false)
     *   file              (file, required, image/png or image/jpeg)
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('SIGNATURE_CREATE')")
    public ResponseEntity<SignatureResponse> create(
            @Valid @ModelAttribute CreateSignatureRequest request) {

        boolean asDefault = Boolean.TRUE.equals(request.defaultSignature());
        SignatureResponse created = service.create(request.label(), asDefault, request.file());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SIGNATURE_UPDATE')")
    public ResponseEntity<SignatureResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateSignatureRequest request) {
        return ResponseEntity.ok(service.update(id, request));
    }

    @PatchMapping("/{id}/default")
    @PreAuthorize("hasAuthority('SIGNATURE_UPDATE')")
    public ResponseEntity<SignatureResponse> setAsDefault(@PathVariable UUID id) {
        return ResponseEntity.ok(service.setAsDefault(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SIGNATURE_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('SIGNATURE_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        service.purge(id);
        return ResponseEntity.noContent().build();
    }
}