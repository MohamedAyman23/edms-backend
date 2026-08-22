package com.almanara.edms.supplier;

import com.almanara.edms.supplier.dto.SupplierRequest;
import com.almanara.edms.supplier.dto.SupplierResponse;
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
@RequestMapping("/api/v1/suppliers")
@RequiredArgsConstructor
public class SupplierController extends AbstractCrudController<UUID, SupplierResponse, SupplierRequest> {

    private final SupplierService service;

    @Override
    protected AbstractCrudService<?, UUID, SupplierResponse, SupplierRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('SUPPLIER_READ')")
    public ResponseEntity<PageResponse<SupplierResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SUPPLIER_READ')")
    public ResponseEntity<SupplierResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('SUPPLIER_CREATE')")
    public ResponseEntity<SupplierResponse> create(@Valid @RequestBody SupplierRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SUPPLIER_UPDATE')")
    public ResponseEntity<SupplierResponse> update(@PathVariable UUID id, @Valid @RequestBody SupplierRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SUPPLIER_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('SUPPLIER_VIEW_DELETED')")
    public ResponseEntity<PageResponse<SupplierResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('SUPPLIER_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}