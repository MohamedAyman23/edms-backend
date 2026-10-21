package com.almanara.edms.settings.controller;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.web.AbstractCrudController;
import com.almanara.edms.settings.dto.SystemSettingRequest;
import com.almanara.edms.settings.dto.SystemSettingResponse;
import com.almanara.edms.settings.service.SystemSettingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/settings")
@RequiredArgsConstructor
public class SystemSettingController extends AbstractCrudController<UUID, SystemSettingResponse, SystemSettingRequest> {

    private final SystemSettingService service;

    @Override
    protected SystemSettingService service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('SETTINGS_READ')")
    public ResponseEntity<PageResponse<SystemSettingResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SETTINGS_READ')")
    public ResponseEntity<SystemSettingResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('SETTINGS_CREATE')")
    public ResponseEntity<SystemSettingResponse> create(@Valid @RequestBody SystemSettingRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SETTINGS_UPDATE')")
    public ResponseEntity<SystemSettingResponse> update(@PathVariable UUID id, @Valid @RequestBody SystemSettingRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SETTINGS_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('SYSTEM_SETTING_VIEW_DELETED')")
    public ResponseEntity<PageResponse<SystemSettingResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('SYSTEM_SETTING_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }

    @GetMapping("/key/{key}")
    @PreAuthorize("hasAuthority('SETTINGS_READ')")
    public ResponseEntity<String> getSetting(@PathVariable String key) {
        return service.getValue(key)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}