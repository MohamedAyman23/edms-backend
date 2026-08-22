package com.almanara.edms.customsbroker;

import com.almanara.edms.customsbroker.dto.CustomsBrokerRequest;
import com.almanara.edms.customsbroker.dto.CustomsBrokerResponse;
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
@RequestMapping("/api/v1/customs-brokers")
@RequiredArgsConstructor
public class CustomsBrokerController extends AbstractCrudController<UUID, CustomsBrokerResponse, CustomsBrokerRequest> {

    private final CustomsBrokerService service;

    @Override
    protected AbstractCrudService<?, UUID, CustomsBrokerResponse, CustomsBrokerRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('CUSTOMS_BROKER_READ')")
    public ResponseEntity<PageResponse<CustomsBrokerResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMS_BROKER_READ')")
    public ResponseEntity<CustomsBrokerResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('CUSTOMS_BROKER_CREATE')")
    public ResponseEntity<CustomsBrokerResponse> create(@Valid @RequestBody CustomsBrokerRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMS_BROKER_UPDATE')")
    public ResponseEntity<CustomsBrokerResponse> update(@PathVariable UUID id, @Valid @RequestBody CustomsBrokerRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMS_BROKER_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('CUSTOMS_BROKER_VIEW_DELETED')")
    public ResponseEntity<PageResponse<CustomsBrokerResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('CUSTOMS_BROKER_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}