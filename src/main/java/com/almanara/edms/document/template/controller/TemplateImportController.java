package com.almanara.edms.document.template.controller;

import com.almanara.edms.document.template.dto.ImportTemplateResponse;
import com.almanara.edms.document.template.dto.TemplateValidationResult;
import com.almanara.edms.document.template.service.TemplateVersionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

/**
 * Flow B – Upload templates with manual placeholders (Power User).
 * Handles validation, import, and preview for Excel, PDF, and Word.
 */
@RestController
@RequestMapping("/api/v1/template-imports")
@RequiredArgsConstructor
public class TemplateImportController {

    private final TemplateVersionService service;

    // ==================== EXCEL ====================
    @PostMapping("/validate-excel")
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<TemplateValidationResult> validateExcel(@RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok(service.validateExcelTemplate(file));
    }

    @PostMapping("/import-excel")
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<ImportTemplateResponse> importExcel(
            @RequestParam UUID documentTypeId,
            @RequestParam String name,
            @RequestParam String format,
            @RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok(service.importFromExcel(documentTypeId, name, format, file));
    }

    @GetMapping("/{versionId}/preview-excel")
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<byte[]> previewExcel(@PathVariable UUID versionId) {
        byte[] content = service.previewVersion(versionId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"preview.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(content);
    }

    // ==================== PDF ====================
    @PostMapping("/validate-pdf")
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<TemplateValidationResult> validatePdf(@RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok(service.validatePdfTemplate(file));
    }

    @PostMapping("/import-pdf")
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<ImportTemplateResponse> importPdf(
            @RequestParam UUID documentTypeId,
            @RequestParam String name,
            @RequestParam String format,
            @RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok(service.importFromPdf(documentTypeId, name, format, file));
    }

    @GetMapping("/{versionId}/preview-pdf")
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<byte[]> previewPdf(@PathVariable UUID versionId) {
        byte[] content = service.previewPdfVersion(versionId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"preview.pdf\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(content);
    }

    // ==================== WORD ====================
    @PostMapping("/validate-word")
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<TemplateValidationResult> validateWord(@RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok(service.validateWordTemplate(file));
    }

    @PostMapping("/import-word")
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<ImportTemplateResponse> importWord(
            @RequestParam UUID documentTypeId,
            @RequestParam String name,
            @RequestParam String format,
            @RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok(service.importFromWord(documentTypeId, name, format, file));
    }

    @GetMapping("/{versionId}/preview-word")
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<byte[]> previewWord(@PathVariable UUID versionId) {
        byte[] content = service.previewWordVersion(versionId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"preview.docx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .body(content);
    }
}