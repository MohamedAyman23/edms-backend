package com.almanara.edms.document.template.controller;

import com.almanara.edms.document.template.dto.TemplateVersionRequest;
import com.almanara.edms.document.template.dto.TemplateVersionResponse;
import com.almanara.edms.document.template.service.TemplateVersionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Shared version lifecycle – common to all flows.
 */
@RestController
@RequestMapping("/api/v1/template-versions")
@RequiredArgsConstructor
public class TemplateVersionController {

    private final TemplateVersionService service;
    private final com.almanara.edms.document.template.service.TemplateMappingService mappingService;

    /** The cells of the stored file, which hold tokens, and the token validation. */
    @GetMapping("/{versionId}/analysis")
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<com.almanara.edms.document.template.dto.TemplateVersionAnalysis> analysis(
            @PathVariable UUID versionId) throws java.io.IOException {
        return ResponseEntity.ok(mappingService.describeVersion(versionId));
    }

    /** The template file exactly as stored (tokens included). */
    @GetMapping("/{versionId}/file")
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<byte[]> file(@PathVariable UUID versionId) {
        var file = mappingService.versionFile(versionId, false, service::previewVersion);
        return attachment(file.bytes(), file.fileName());
    }

    /** The template rendered with sample data, to check how it will look. */
    @GetMapping("/{versionId}/preview")
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<byte[]> preview(@PathVariable UUID versionId) {
        var file = mappingService.versionFile(versionId, true, service::previewVersion);
        return attachment(file.bytes(), file.fileName());
    }

    private static ResponseEntity<byte[]> attachment(byte[] bytes, String fileName) {
        return ResponseEntity.ok()
                .header("Content-Disposition",
                        org.springframework.http.ContentDisposition.attachment()
                                .filename(fileName.replaceAll("[^A-Za-z0-9._-]", "_")).build().toString())
                .header("Content-Type", "application/octet-stream")
                .body(bytes);
    }

    @PostMapping("/templates/{templateId}/versions")
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<TemplateVersionResponse> createDraft(
            @PathVariable UUID templateId,
            @Valid @RequestBody TemplateVersionRequest request) {
        return ResponseEntity.ok(service.createDraft(templateId, request));
    }

    @PatchMapping("/{versionId}/publish")
    @PreAuthorize("hasAuthority('TEMPLATE_PUBLISH')")
    public ResponseEntity<TemplateVersionResponse> publish(@PathVariable UUID versionId) {
        return ResponseEntity.ok(service.publish(versionId));
    }

    @GetMapping("/templates/{templateId}/versions")
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<List<TemplateVersionResponse>> getVersions(@PathVariable UUID templateId) {
        return ResponseEntity.ok(service.getVersionsForTemplate(templateId));
    }

    @GetMapping("/{versionId}")
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<TemplateVersionResponse> getVersion(@PathVariable UUID versionId) {
        return ResponseEntity.ok(service.getVersion(versionId));
    }

    @GetMapping("/latest")
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<TemplateVersionResponse> getLatestPublished(
            @RequestParam UUID documentTypeId,
            @RequestParam String format) {
        return ResponseEntity.ok(service.getLatestPublishedVersion(documentTypeId, format));
    }

    @DeleteMapping("/{versionId}")
    @PreAuthorize("hasAuthority('TEMPLATE_DELETE')")
    public ResponseEntity<Void> deleteDraft(@PathVariable UUID versionId) {
        service.deleteDraft(versionId);
        return ResponseEntity.noContent().build();
    }
}