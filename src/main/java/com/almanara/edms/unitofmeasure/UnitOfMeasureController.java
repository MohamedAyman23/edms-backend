package com.almanara.edms.unitofmeasure;

import com.almanara.edms.unitofmeasure.dto.UnitOfMeasureRequest;
import com.almanara.edms.unitofmeasure.dto.UnitOfMeasureResponse;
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
@RequestMapping("/api/v1/units-of-measure")
@RequiredArgsConstructor
public class UnitOfMeasureController extends AbstractCrudController<UUID, UnitOfMeasureResponse, UnitOfMeasureRequest> {

    private final UnitOfMeasureService service;

    @Override
    protected AbstractCrudService<?, UUID, UnitOfMeasureResponse, UnitOfMeasureRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('UNIT_OF_MEASURE_READ')")
    public ResponseEntity<PageResponse<UnitOfMeasureResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('UNIT_OF_MEASURE_READ')")
    public ResponseEntity<UnitOfMeasureResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('UNIT_OF_MEASURE_CREATE')")
    public ResponseEntity<UnitOfMeasureResponse> create(@Valid @RequestBody UnitOfMeasureRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('UNIT_OF_MEASURE_UPDATE')")
    public ResponseEntity<UnitOfMeasureResponse> update(@PathVariable UUID id, @Valid @RequestBody UnitOfMeasureRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('UNIT_OF_MEASURE_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('UNIT_OF_MEASURE_VIEW_DELETED')")
    public ResponseEntity<PageResponse<UnitOfMeasureResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('UNIT_OF_MEASURE_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}