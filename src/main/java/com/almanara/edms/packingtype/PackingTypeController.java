package com.almanara.edms.packingtype;

import com.almanara.edms.packingtype.dto.PackingTypeRequest;
import com.almanara.edms.packingtype.dto.PackingTypeResponse;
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

/**
 * REST controller for PackingType endpoints.
 */
@RestController
@RequestMapping("/api/v1/packing-types")
@RequiredArgsConstructor
public class PackingTypeController extends AbstractCrudController<UUID, PackingTypeResponse, PackingTypeRequest> {

    private final PackingTypeService service;

    @Override
    protected AbstractCrudService<?, UUID, PackingTypeResponse, PackingTypeRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('PACKING_TYPE_READ')")
    public ResponseEntity<PageResponse<PackingTypeResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('PACKING_TYPE_READ')")
    public ResponseEntity<PackingTypeResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('PACKING_TYPE_CREATE')")
    public ResponseEntity<PackingTypeResponse> create(@Valid @RequestBody PackingTypeRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PACKING_TYPE_UPDATE')")
    public ResponseEntity<PackingTypeResponse> update(@PathVariable UUID id, @Valid @RequestBody PackingTypeRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('PACKING_TYPE_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('PACKING_TYPE_VIEW_DELETED')")
    public ResponseEntity<PageResponse<PackingTypeResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('PACKING_TYPE_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}