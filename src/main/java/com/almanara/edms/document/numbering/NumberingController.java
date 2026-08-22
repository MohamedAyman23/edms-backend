package com.almanara.edms.document.numbering;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.document.numbering.dto.GeneratedNumberResponse;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationRequest;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationResponse;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/numbering")
@RequiredArgsConstructor
public class NumberingController {

    private final NumberingService numberingService;

    // ==================== EXISTING ENDPOINT ====================

    @PostMapping("/generate/{documentTypeCode}")
    @PreAuthorize("hasAuthority('DOCUMENT_GENERATE')")
    public ResponseEntity<GeneratedNumberResponse> generateNumber(@PathVariable String documentTypeCode) {
        String number = numberingService.generateNextNumber(documentTypeCode);
        return ResponseEntity.ok(new GeneratedNumberResponse(number));
    }

    // ==================== CRUD ENDPOINTS ====================

    @GetMapping("/configurations")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_READ')")
    public ResponseEntity<PageResponse<NumberingConfigurationResponse>> listConfigurations(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(numberingService.findAllConfigurations(filter, search, pageable));
    }

    @GetMapping("/configurations/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_READ')")
    public ResponseEntity<NumberingConfigurationResponse> getConfigurationById(@PathVariable UUID id) {
        return ResponseEntity.ok(numberingService.findConfigurationById(id));
    }

    @GetMapping("/configurations/by-document-type/{documentTypeCode}")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_READ')")
    public ResponseEntity<NumberingConfigurationResponse> getConfigurationByDocumentType(
            @PathVariable String documentTypeCode) {
        return ResponseEntity.ok(numberingService.findConfigurationByDocumentTypeCode(documentTypeCode));
    }

    @PostMapping("/configurations")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_CREATE')")
    public ResponseEntity<NumberingConfigurationResponse> createConfiguration(
            @Valid @RequestBody NumberingConfigurationRequest request) {
        return ResponseEntity.ok(numberingService.createConfiguration(request));
    }

    @PutMapping("/configurations/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_UPDATE')")
    public ResponseEntity<NumberingConfigurationResponse> updateConfiguration(
            @PathVariable UUID id,
            @Valid @RequestBody NumberingConfigurationRequest request) {
        return ResponseEntity.ok(numberingService.updateConfiguration(id, request));
    }

    @DeleteMapping("/configurations/{id}")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_DELETE')")
    public ResponseEntity<Void> deleteConfiguration(@PathVariable UUID id) {
        numberingService.deleteConfiguration(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/configurations/deleted")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_VIEW_DELETED')")
    public ResponseEntity<PageResponse<NumberingConfigurationResponse>> listDeletedConfigurations(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(numberingService.findAllDeletedConfigurations(filter, search, pageable));
    }

    @DeleteMapping("/configurations/{id}/purge")
    @PreAuthorize("hasAuthority('DOCUMENT_TYPE_PURGE')")
    public ResponseEntity<Void> purgeConfiguration(@PathVariable UUID id) {
        numberingService.purgeConfiguration(id);
        return ResponseEntity.noContent().build();
    }
}