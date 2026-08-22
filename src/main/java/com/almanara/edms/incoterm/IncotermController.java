package com.almanara.edms.incoterm;

import com.almanara.edms.incoterm.dto.IncotermRequest;
import com.almanara.edms.incoterm.dto.IncotermResponse;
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
 * REST controller for Incoterm endpoints.
 */
@RestController
@RequestMapping("/api/v1/incoterms")
@RequiredArgsConstructor
public class IncotermController extends AbstractCrudController<UUID, IncotermResponse, IncotermRequest> {

    private final IncotermService service;

    @Override
    protected AbstractCrudService<?, UUID, IncotermResponse, IncotermRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('INCOTERM_READ')")
    public ResponseEntity<PageResponse<IncotermResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('INCOTERM_READ')")
    public ResponseEntity<IncotermResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('INCOTERM_CREATE')")
    public ResponseEntity<IncotermResponse> create(@Valid @RequestBody IncotermRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('INCOTERM_UPDATE')")
    public ResponseEntity<IncotermResponse> update(@PathVariable UUID id, @Valid @RequestBody IncotermRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('INCOTERM_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('INCOTERM_VIEW_DELETED')")
    public ResponseEntity<PageResponse<IncotermResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('INCOTERM_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}