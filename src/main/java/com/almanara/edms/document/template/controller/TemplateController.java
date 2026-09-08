package com.almanara.edms.document.template.controller;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.web.AbstractCrudController;
import com.almanara.edms.document.template.dto.CreateTemplateWithVersionRequest;
import com.almanara.edms.document.template.dto.CreateTemplateWithVersionResponse;
import com.almanara.edms.document.template.dto.TemplateRequest;
import com.almanara.edms.document.template.dto.TemplateResponse;
import com.almanara.edms.document.template.service.TemplateService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/templates")
@RequiredArgsConstructor
public class TemplateController extends AbstractCrudController<UUID, TemplateResponse, TemplateRequest> {

    private final TemplateService service;

    @Override
    protected TemplateService service() { return service; }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<PageResponse<TemplateResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('TEMPLATE_READ')")
    public ResponseEntity<TemplateResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<TemplateResponse> create(@Valid @RequestBody TemplateRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('TEMPLATE_UPDATE')")
    public ResponseEntity<TemplateResponse> update(@PathVariable UUID id, @Valid @RequestBody TemplateRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('TEMPLATE_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('TEMPLATE_VIEW_DELETED')")
    public ResponseEntity<PageResponse<TemplateResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('TEMPLATE_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }

    @PostMapping("/with-version")
    @PreAuthorize("hasAuthority('TEMPLATE_CREATE')")
    public ResponseEntity<CreateTemplateWithVersionResponse> createWithVersion(
            @Valid @RequestBody CreateTemplateWithVersionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createWithVersion(request));
    }
}