package com.almanara.edms.shippingline;

import com.almanara.edms.shippingline.dto.ShippingLineRequest;
import com.almanara.edms.shippingline.dto.ShippingLineResponse;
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
@RequestMapping("/api/v1/shipping-lines")
@RequiredArgsConstructor
public class ShippingLineController extends AbstractCrudController<UUID, ShippingLineResponse, ShippingLineRequest> {

    private final ShippingLineService service;

    @Override
    protected AbstractCrudService<?, UUID, ShippingLineResponse, ShippingLineRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('SHIPPING_LINE_READ')")
    public ResponseEntity<PageResponse<ShippingLineResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPPING_LINE_READ')")
    public ResponseEntity<ShippingLineResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('SHIPPING_LINE_CREATE')")
    public ResponseEntity<ShippingLineResponse> create(@Valid @RequestBody ShippingLineRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPPING_LINE_UPDATE')")
    public ResponseEntity<ShippingLineResponse> update(@PathVariable UUID id, @Valid @RequestBody ShippingLineRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPPING_LINE_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('SHIPPING_LINE_VIEW_DELETED')")
    public ResponseEntity<PageResponse<ShippingLineResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('SHIPPING_LINE_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}