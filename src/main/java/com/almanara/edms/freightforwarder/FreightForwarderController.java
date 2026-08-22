package com.almanara.edms.freightforwarder;

import com.almanara.edms.freightforwarder.dto.FreightForwarderRequest;
import com.almanara.edms.freightforwarder.dto.FreightForwarderResponse;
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
 * REST controller for FreightForwarder endpoints.
 */
@RestController
@RequestMapping("/api/v1/freight-forwarders")
@RequiredArgsConstructor
public class FreightForwarderController extends AbstractCrudController<UUID, FreightForwarderResponse, FreightForwarderRequest> {

    private final FreightForwarderService service;

    @Override
    protected AbstractCrudService<?, UUID, FreightForwarderResponse, FreightForwarderRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('FREIGHT_FORWARDER_READ')")
    public ResponseEntity<PageResponse<FreightForwarderResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('FREIGHT_FORWARDER_READ')")
    public ResponseEntity<FreightForwarderResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('FREIGHT_FORWARDER_CREATE')")
    public ResponseEntity<FreightForwarderResponse> create(@Valid @RequestBody FreightForwarderRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('FREIGHT_FORWARDER_UPDATE')")
    public ResponseEntity<FreightForwarderResponse> update(@PathVariable UUID id, @Valid @RequestBody FreightForwarderRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('FREIGHT_FORWARDER_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('FREIGHT_FORWARDER_VIEW_DELETED')")
    public ResponseEntity<PageResponse<FreightForwarderResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('FREIGHT_FORWARDER_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}