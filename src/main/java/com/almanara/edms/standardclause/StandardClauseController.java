package com.almanara.edms.standardclause;

import com.almanara.edms.standardclause.dto.StandardClauseRequest;
import com.almanara.edms.standardclause.dto.StandardClauseResponse;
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
@RequestMapping("/api/v1/standard-clauses")
@RequiredArgsConstructor
public class StandardClauseController extends AbstractCrudController<UUID, StandardClauseResponse, StandardClauseRequest> {

    private final StandardClauseService service;

    @Override
    protected AbstractCrudService<?, UUID, StandardClauseResponse, StandardClauseRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('STANDARD_CLAUSE_READ')")
    public ResponseEntity<PageResponse<StandardClauseResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('STANDARD_CLAUSE_READ')")
    public ResponseEntity<StandardClauseResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('STANDARD_CLAUSE_CREATE')")
    public ResponseEntity<StandardClauseResponse> create(@Valid @RequestBody StandardClauseRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('STANDARD_CLAUSE_UPDATE')")
    public ResponseEntity<StandardClauseResponse> update(@PathVariable UUID id, @Valid @RequestBody StandardClauseRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('STANDARD_CLAUSE_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('STANDARD_CLAUSE_VIEW_DELETED')")
    public ResponseEntity<PageResponse<StandardClauseResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('STANDARD_CLAUSE_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}