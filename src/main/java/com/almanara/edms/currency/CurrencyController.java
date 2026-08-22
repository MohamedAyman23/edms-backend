package com.almanara.edms.currency;

import com.almanara.edms.currency.dto.CurrencyRequest;
import com.almanara.edms.currency.dto.CurrencyResponse;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.web.AbstractCrudController;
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
@RequestMapping("/api/v1/currencies")
@RequiredArgsConstructor
public class CurrencyController extends AbstractCrudController<UUID, CurrencyResponse, CurrencyRequest> {

    private final CurrencyService service;

    @Override
    protected AbstractCrudService<?, UUID, CurrencyResponse, CurrencyRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('CURRENCY_READ')")
    public ResponseEntity<PageResponse<CurrencyResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('CURRENCY_READ')")
    public ResponseEntity<CurrencyResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('CURRENCY_CREATE')")
    public ResponseEntity<CurrencyResponse> create(@Valid @RequestBody CurrencyRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('CURRENCY_UPDATE')")
    public ResponseEntity<CurrencyResponse> update(@PathVariable UUID id, @Valid @RequestBody CurrencyRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('CURRENCY_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('CURRENCY_VIEW_DELETED')")
    public ResponseEntity<PageResponse<CurrencyResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('CURRENCY_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}