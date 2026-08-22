package com.almanara.edms.inspectioncompany;

import com.almanara.edms.inspectioncompany.dto.InspectionCompanyRequest;
import com.almanara.edms.inspectioncompany.dto.InspectionCompanyResponse;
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
 * REST controller for InspectionCompany endpoints.
 */
@RestController
@RequestMapping("/api/v1/inspection-companies")
@RequiredArgsConstructor
public class InspectionCompanyController extends AbstractCrudController<UUID, InspectionCompanyResponse, InspectionCompanyRequest> {

    private final InspectionCompanyService service;

    @Override
    protected AbstractCrudService<?, UUID, InspectionCompanyResponse, InspectionCompanyRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('INSPECTION_COMPANY_READ')")
    public ResponseEntity<PageResponse<InspectionCompanyResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('INSPECTION_COMPANY_READ')")
    public ResponseEntity<InspectionCompanyResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('INSPECTION_COMPANY_CREATE')")
    public ResponseEntity<InspectionCompanyResponse> create(@Valid @RequestBody InspectionCompanyRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('INSPECTION_COMPANY_UPDATE')")
    public ResponseEntity<InspectionCompanyResponse> update(@PathVariable UUID id, @Valid @RequestBody InspectionCompanyRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('INSPECTION_COMPANY_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('INSPECTION_COMPANY_VIEW_DELETED')")
    public ResponseEntity<PageResponse<InspectionCompanyResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('INSPECTION_COMPANY_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}