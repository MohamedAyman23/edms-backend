package com.almanara.edms.shippingmark;

import com.almanara.edms.shippingmark.dto.ShippingMarkTemplateRequest;
import com.almanara.edms.shippingmark.dto.ShippingMarkTemplateResponse;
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
@RequestMapping("/api/v1/shipping-marks")
@RequiredArgsConstructor
public class ShippingMarkTemplateController extends AbstractCrudController<UUID, ShippingMarkTemplateResponse, ShippingMarkTemplateRequest> {

    private final ShippingMarkTemplateService service;

    @Override
    protected AbstractCrudService<?, UUID, ShippingMarkTemplateResponse, ShippingMarkTemplateRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('SHIPPING_MARK_READ')")
    public ResponseEntity<PageResponse<ShippingMarkTemplateResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPPING_MARK_READ')")
    public ResponseEntity<ShippingMarkTemplateResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('SHIPPING_MARK_CREATE')")
    public ResponseEntity<ShippingMarkTemplateResponse> create(@Valid @RequestBody ShippingMarkTemplateRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPPING_MARK_UPDATE')")
    public ResponseEntity<ShippingMarkTemplateResponse> update(@PathVariable UUID id, @Valid @RequestBody ShippingMarkTemplateRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SHIPPING_MARK_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('SHIPPING_MARK_VIEW_DELETED')")
    public ResponseEntity<PageResponse<ShippingMarkTemplateResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('SHIPPING_MARK_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}