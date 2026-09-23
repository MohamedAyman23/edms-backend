package com.almanara.edms.finance.settings.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.finance.settings.dto.FinanceSettingsRequest;
import com.almanara.edms.finance.settings.dto.FinanceSettingsResponse;
import com.almanara.edms.finance.settings.service.FinanceSettingsService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Finance settings — a singleton resource.
 *
 * Two endpoints only:
 *   GET  /api/v1/finance-settings   read the current settings
 *   PUT  /api/v1/finance-settings   update them
 *
 * No POST (the row is seeded), no DELETE (settings always exist),
 * no list (there's only one).
 */
@RestController
@RequestMapping("/api/v1/finance-settings")
@RequiredArgsConstructor
public class FinanceSettingsController {

    private final FinanceSettingsService service;

    @GetMapping
    @PreAuthorize("hasAuthority('FINANCE_SETTINGS_READ')")
    public ResponseEntity<FinanceSettingsResponse> get() {
        return ResponseEntity.ok(service.get());
    }

    @PutMapping
    @PreAuthorize("hasAuthority('FINANCE_SETTINGS_UPDATE')")
    public ResponseEntity<FinanceSettingsResponse> update(
            @Valid @RequestBody FinanceSettingsRequest request) {
        return ResponseEntity.ok(service.update(request));
    }
}