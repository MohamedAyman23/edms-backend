package com.almanara.edms.productspec;

import com.almanara.edms.productspec.dto.ProductSpecificationRequest;
import com.almanara.edms.productspec.dto.ProductSpecificationResponse;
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
@RequestMapping("/api/v1/product-specifications")
@RequiredArgsConstructor
public class ProductSpecificationController extends AbstractCrudController<UUID, ProductSpecificationResponse, ProductSpecificationRequest> {

    private final ProductSpecificationService service;

    @Override
    protected AbstractCrudService<?, UUID, ProductSpecificationResponse, ProductSpecificationRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('PRODUCT_SPECIFICATION_READ')")
    public ResponseEntity<PageResponse<ProductSpecificationResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('PRODUCT_SPECIFICATION_READ')")
    public ResponseEntity<ProductSpecificationResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('PRODUCT_SPECIFICATION_CREATE')")
    public ResponseEntity<ProductSpecificationResponse> create(@Valid @RequestBody ProductSpecificationRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PRODUCT_SPECIFICATION_UPDATE')")
    public ResponseEntity<ProductSpecificationResponse> update(@PathVariable UUID id, @Valid @RequestBody ProductSpecificationRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('PRODUCT_SPECIFICATION_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('PRODUCT_SPECIFICATION_VIEW_DELETED')")
    public ResponseEntity<PageResponse<ProductSpecificationResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('PRODUCT_SPECIFICATION_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}