package com.almanara.edms.shippingterm;

import com.almanara.edms.shippingterm.dto.ShippingTermRequest;
import com.almanara.edms.shippingterm.dto.ShippingTermResponse;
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
@RequestMapping("/api/v1/shipping-terms")
@RequiredArgsConstructor
public class ShippingTermController extends AbstractCrudController<UUID, ShippingTermResponse, ShippingTermRequest> {

    private final ShippingTermService service;

    @Override
    protected AbstractCrudService<?, UUID, ShippingTermResponse, ShippingTermRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('SHIPPING_TERM_READ')")
    public ResponseEntity<PageResponse<ShippingTermResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPPING_TERM_READ')")
    public ResponseEntity<ShippingTermResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('SHIPPING_TERM_CREATE')")
    public ResponseEntity<ShippingTermResponse> create(@Valid @RequestBody ShippingTermRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPPING_TERM_UPDATE')")
    public ResponseEntity<ShippingTermResponse> update(@PathVariable UUID id,
            @Valid @RequestBody ShippingTermRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPPING_TERM_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('SHIPPING_TERM_VIEW_DELETED')")
    public ResponseEntity<PageResponse<ShippingTermResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('SHIPPING_TERM_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}