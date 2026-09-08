package com.almanara.edms.document.template.controller;

import java.io.IOException;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.document.template.dto.AnalyzeResponse;
import com.almanara.edms.document.template.dto.CreateFromMappingResponse;
import com.almanara.edms.document.template.dto.TemplateMappingRequest;
import com.almanara.edms.document.template.service.TemplateMappingService;

import lombok.RequiredArgsConstructor;

/**
 * Flow C – UI Mapper (Business User).
 * Detects static texts from an uploaded file, allows mapping via UI,
 * and injects placeholders automatically.
 */
@RestController
@RequestMapping("/api/v1/template-mapper")
@RequiredArgsConstructor
public class TemplateMappingController {

    private final TemplateMappingService mappingService;

    @PostMapping("/upload-and-analyze")
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<AnalyzeResponse> uploadAndAnalyze(
            @RequestParam UUID documentTypeId,
            @RequestParam String name,
            @RequestParam String format,
            @RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok(mappingService.analyzeFile(file, documentTypeId, name, format));
    }

    @PostMapping("/create-from-mapping")
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<CreateFromMappingResponse> createFromMapping(
            @RequestBody TemplateMappingRequest request) throws IOException {
        return ResponseEntity.ok(mappingService.createFromMapping(request));
    }
}