package com.almanara.edms.bank;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.bank.dto.BankRequest;
import com.almanara.edms.bank.dto.BankResponse;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.web.AbstractCrudController;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/banks")
@RequiredArgsConstructor
public class BankController extends AbstractCrudController<UUID, BankResponse, BankRequest> {

    private final BankService service;

    @Override
    protected AbstractCrudService<?, UUID, BankResponse, BankRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('BANK_READ')")
    public ResponseEntity<PageResponse<BankResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('BANK_READ')")
    public ResponseEntity<BankResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('BANK_CREATE')")
    public ResponseEntity<BankResponse> create(@Valid @RequestBody BankRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('BANK_UPDATE')")
    public ResponseEntity<BankResponse> update(@PathVariable UUID id, @Valid @RequestBody BankRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('BANK_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('BANK_VIEW_DELETED')")
    public ResponseEntity<PageResponse<BankResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('BANK_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }

    // ==================== PRIMARY MANAGEMENT ====================

    /**
     * Marks this bank account as the primary for its currency. Demotes
     * any previously-primary account for the same currency. The frontend
     * uses this from the "Set as primary" toggle on the Bank Accounts
     * list, without needing to PUT the whole record.
     */
    @PatchMapping("/{id}/primary")
    @PreAuthorize("hasAuthority('BANK_UPDATE')")
    public ResponseEntity<BankResponse> setAsPrimary(@PathVariable UUID id) {
        return ResponseEntity.ok(service.setAsPrimary(id));
    }
}