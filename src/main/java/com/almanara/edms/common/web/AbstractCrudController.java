package com.almanara.edms.common.web;

import java.io.Serializable;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.service.AbstractCrudService;

import jakarta.validation.Valid;

/**
 * Base REST controller supplying the standard list / get / create / update / delete
 * endpoints for a resource, including pagination, sorting, per-field filtering
 * ({@code ?filter=field:op:value}) and free-text search ({@code ?search=}).
 * <p>
 * Concrete controllers only add the {@code @RequestMapping} + {@code @PreAuthorize}
 * annotations (permission checks are resource-specific and deliberately not
 * centralized here so each module states its own required permission explicitly).
 */
public abstract class AbstractCrudController<ID extends Serializable, RES, REQ> {

    protected abstract AbstractCrudService<?, ID, RES, REQ> service();

    @GetMapping
    public ResponseEntity<PageResponse<RES>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(service().findAll(filter, search, pageable));
    }

    @GetMapping("/{id}")
    public ResponseEntity<RES> getById(@PathVariable ID id) {
        return ResponseEntity.ok(service().findById(id));
    }

    @PostMapping
    public ResponseEntity<RES> create(@Valid @RequestBody REQ request) {
        RES created = service().create(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/{id}")
    public ResponseEntity<RES> update(@PathVariable ID id, @Valid @RequestBody REQ request) {
        return ResponseEntity.ok(service().update(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable ID id) {
        service().delete(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * Lists soft-deleted records only (active = false), paged. Same
     * filter/search/sort query-param shape as list(). Concrete controllers
     * re-declare this with @Override and their own @PreAuthorize
     * (e.g. hasAuthority('SUPPLIER_VIEW_DELETED')), matching every other
     * method in this class.
     */
    @GetMapping("/deleted")
    public ResponseEntity<PageResponse<RES>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(service().findAllDeleted(filter, search, pageable));
    }

    /**
     * Permanently removes an already soft-deleted record. Concrete
     * controllers re-declare this with @Override and their own
     * @PreAuthorize (e.g. hasAuthority('SUPPLIER_PURGE')) — deliberately a
     * separate authority from delete(), since purging is irreversible.
     */
    @DeleteMapping("/{id}/purge")
    public ResponseEntity<Void> purge(@PathVariable ID id) {
        service().purge(id);
        return ResponseEntity.noContent().build();
    }
}