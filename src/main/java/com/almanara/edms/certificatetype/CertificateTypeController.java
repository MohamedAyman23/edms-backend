package com.almanara.edms.certificatetype;

import com.almanara.edms.certificatetype.dto.CertificateTypeRequest;
import com.almanara.edms.certificatetype.dto.CertificateTypeResponse;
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
@RequestMapping("/api/v1/certificate-types")
@RequiredArgsConstructor
public class CertificateTypeController
        extends AbstractCrudController<UUID, CertificateTypeResponse, CertificateTypeRequest> {

    private final CertificateTypeService service;

    @Override
    protected AbstractCrudService<?, UUID, CertificateTypeResponse, CertificateTypeRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('CERTIFICATE_TYPE_READ')")
    public ResponseEntity<PageResponse<CertificateTypeResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('CERTIFICATE_TYPE_READ')")
    public ResponseEntity<CertificateTypeResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('CERTIFICATE_TYPE_CREATE')")
    public ResponseEntity<CertificateTypeResponse> create(@Valid @RequestBody CertificateTypeRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('CERTIFICATE_TYPE_UPDATE')")
    public ResponseEntity<CertificateTypeResponse> update(@PathVariable UUID id,
            @Valid @RequestBody CertificateTypeRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('CERTIFICATE_TYPE_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    // Additional endpoints for listing deleted certificate types and purging them

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('CERTIFICATE_TYPE_VIEW_DELETED')")
    public ResponseEntity<PageResponse<CertificateTypeResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('CERTIFICATE_TYPE_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}
