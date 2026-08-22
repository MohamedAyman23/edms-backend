package com.almanara.edms.paymentterm;

import com.almanara.edms.paymentterm.dto.PaymentTermRequest;
import com.almanara.edms.paymentterm.dto.PaymentTermResponse;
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
@RequestMapping("/api/v1/payment-terms")
@RequiredArgsConstructor
public class PaymentTermController extends AbstractCrudController<UUID, PaymentTermResponse, PaymentTermRequest> {

    private final PaymentTermService service;

    @Override
    protected AbstractCrudService<?, UUID, PaymentTermResponse, PaymentTermRequest> service() {
        return service;
    }

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('PAYMENT_TERM_READ')")
    public ResponseEntity<PageResponse<PaymentTermResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('PAYMENT_TERM_READ')")
    public ResponseEntity<PaymentTermResponse> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('PAYMENT_TERM_CREATE')")
    public ResponseEntity<PaymentTermResponse> create(@Valid @RequestBody PaymentTermRequest request) {
        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PAYMENT_TERM_UPDATE')")
    public ResponseEntity<PaymentTermResponse> update(@PathVariable UUID id, @Valid @RequestBody PaymentTermRequest request) {
        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('PAYMENT_TERM_DELETE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('PAYMENT_TERM_VIEW_DELETED')")
    public ResponseEntity<PageResponse<PaymentTermResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('PAYMENT_TERM_PURGE')")
    public ResponseEntity<Void> purge(@PathVariable UUID id) {
        return super.purge(id);
    }
}