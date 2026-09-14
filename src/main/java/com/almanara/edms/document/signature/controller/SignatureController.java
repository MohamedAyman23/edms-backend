package com.almanara.edms.document.signature.controller;

import java.util.List;
import java.util.UUID;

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

import com.almanara.edms.document.signature.dto.CreateSignatureRequest;
import com.almanara.edms.document.signature.dto.SignatureResponse;
import com.almanara.edms.document.signature.dto.UpdateSignatureRequest;
import com.almanara.edms.document.signature.service.SignatureService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Signature Manager.
 *
 * Endpoints:
 *   GET    /api/v1/signatures                  "Saved Signatures" list (owner-scoped)
 *   POST   /api/v1/signatures                  multipart upload
 *                                              (both "Upload Image" and
 *                                              "Draw Signature" tabs use this)
 *   PUT    /api/v1/signatures/{id}             rename label
 *   PATCH  /api/v1/signatures/{id}/default     set as default
 *   DELETE /api/v1/signatures/{id}             soft delete
 *   DELETE /api/v1/signatures/{id}/purge       hard delete
 */
@RestController
@RequestMapping("/api/v1/signatures")
@RequiredArgsConstructor
@Validated
public class SignatureController {

    private final SignatureService service;

    @GetMapping
    @PreAuthorize("hasAuthority('SIGNATURE_READ')")
    public ResponseEntity<List<SignatureResponse>> listMine() {
        return ResponseEntity.ok(service.listMine());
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