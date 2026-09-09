package com.almanara.edms.customer;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.web.AbstractCrudController;
import com.almanara.edms.customer.dto.CustomerRequest;
import com.almanara.edms.customer.dto.CustomerResponse;
import com.almanara.edms.customer.dto.CustomerWithStatisticsResponse;
import com.almanara.edms.order.dto.OrderPageResponse;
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
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
public class CustomerController
        extends AbstractCrudController<UUID, CustomerResponse, CustomerRequest> {

    private final CustomerService service;

    @Override
    protected AbstractCrudService<?, UUID, CustomerResponse, CustomerRequest> service() {
        return service;
    }

    // =========================================================
    // CUSTOMER CRUD
    // =========================================================

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('CUSTOMER_READ')")
    public ResponseEntity<PageResponse<CustomerResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {

        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMER_READ')")
    public ResponseEntity<CustomerResponse> getById(
            @PathVariable UUID id) {

        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('CUSTOMER_CREATE')")
    public ResponseEntity<CustomerResponse> create(
            @Valid @RequestBody CustomerRequest request) {

        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMER_UPDATE')")
    public ResponseEntity<CustomerResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody CustomerRequest request) {

        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMER_DELETE')")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id) {

        return super.delete(id);
    }

    // =========================================================
    // DELETED
    // =========================================================

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('CUSTOMER_VIEW_DELETED')")
    public ResponseEntity<PageResponse<CustomerResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {

        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('CUSTOMER_PURGE')")
    public ResponseEntity<Void> purge(
            @PathVariable UUID id) {

        return super.purge(id);
    }

    // =========================================================
    // CUSTOMER ORDERS
    // =========================================================

    @GetMapping("/{id}/orders")
    @PreAuthorize("hasAuthority('CUSTOMER_READ')")
    public ResponseEntity<OrderPageResponse> getCustomerOrders(
            @PathVariable UUID id,
            @PageableDefault(size = 20) Pageable pageable) {

        return ResponseEntity.ok(
                service.getCustomerOrders(id, pageable));
    }

    // =========================================================
    // CUSTOMER WITH STATISTICS
    // =========================================================
    @GetMapping("/with-totals")
    @PreAuthorize("hasAuthority('CUSTOMER_READ')")
    public ResponseEntity<PageResponse<CustomerWithStatisticsResponse>> listWithStatistics(
            @PageableDefault(size = 20) Pageable pageable) {

        return ResponseEntity.ok(
                service.findAllWithStatistics(pageable));
    }
}