package com.almanara.edms.containertype;

import com.almanara.edms.containertype.dto.ContainerTypeRequest;
import com.almanara.edms.containertype.dto.ContainerTypeResponse;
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
@RequestMapping("/api/v1/container-types")
@RequiredArgsConstructor
public class ContainerTypeController extends AbstractCrudController<UUID, ContainerTypeResponse, ContainerTypeRequest> {

    private final ContainerTypeService service;

    @Override
    protected AbstractCrudService<?, UUID, ContainerTypeResponse, ContainerTypeRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('CONTAINER_TYPE_READ')")
    public ResponseEntity<PageResponse<ContainerTypeResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('CONTAINER_TYPE_READ')")
    public ResponseEntity<ContainerTypeResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('CONTAINER_TYPE_CREATE')")
    public ResponseEntity<ContainerTypeResponse> create(@Valid @RequestBody ContainerTypeRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('CONTAINER_TYPE_UPDATE')")
    public ResponseEntity<ContainerTypeResponse> update(@PathVariable UUID id,
            @Valid @RequestBody ContainerTypeRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('CONTAINER_TYPE_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('CONTAINER_TYPE_VIEW_DELETED')")
    public ResponseEntity<PageResponse<ContainerTypeResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('CONTAINER_TYPE_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}
