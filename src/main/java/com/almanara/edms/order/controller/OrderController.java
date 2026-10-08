package com.almanara.edms.order.controller;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.web.AbstractCrudController;
import com.almanara.edms.order.dto.CreateOrderWithCustomerRequest;
import com.almanara.edms.order.dto.OrderRequest;
import com.almanara.edms.order.dto.OrderResponse;
import com.almanara.edms.order.service.OrderService;
import jakarta.validation.Valid;
import jakarta.validation.groups.Default;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController
        extends AbstractCrudController<UUID, OrderResponse, OrderRequest> {

    private final OrderService service;

    @Override
    protected AbstractCrudService<?, UUID, OrderResponse, OrderRequest> service() {
        return service;
    }

    // =========================================================
    // ORDER CRUD
    // =========================================================

    @Override
    @GetMapping
    @PreAuthorize("hasAuthority('ORDER_READ')")
    public ResponseEntity<PageResponse<OrderResponse>> list(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {

        return super.list(filter, search, pageable);
    }

    @Override
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('ORDER_READ')")
    public ResponseEntity<OrderResponse> getById(
            @PathVariable UUID id) {

        return super.getById(id);
    }

    @Override
    @PostMapping
    @PreAuthorize("hasAuthority('ORDER_CREATE')")
    public ResponseEntity<OrderResponse> create(
            @Validated({Default.class, OrderRequest.CustomerRequired.class}) @RequestBody OrderRequest request) {

        return super.create(request);
    }

    @Override
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('ORDER_UPDATE')")
    public ResponseEntity<OrderResponse> update(
            @PathVariable UUID id,
            @Validated({Default.class, OrderRequest.CustomerRequired.class}) @RequestBody OrderRequest request) {

        return super.update(id, request);
    }

    @Override
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('ORDER_DELETE')")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id) {

        return super.delete(id);
    }

    // =========================================================
    // DELETED
    // =========================================================

    @Override
    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('ORDER_VIEW_DELETED')")
    public ResponseEntity<PageResponse<OrderResponse>> listDeleted(
            @RequestParam(required = false) List<String> filter,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {

        return super.listDeleted(filter, search, pageable);
    }

    @Override
    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAuthority('ORDER_PURGE')")
    public ResponseEntity<Void> purge(
            @PathVariable UUID id) {

        return super.purge(id);
    }

    // =========================================================
    // CREATE ORDER + NEW CUSTOMER
    // =========================================================

    @PostMapping("/with-customer")
    @PreAuthorize("hasAuthority('ORDER_CREATE') and hasAuthority('CUSTOMER_CREATE')")
    public ResponseEntity<OrderResponse> createWithCustomer(
            @Valid @RequestBody CreateOrderWithCustomerRequest request) {

        OrderResponse response = service.createWithCustomer(request);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    // =========================================================
    // GET BY ORDER NUMBER
    // =========================================================

    // Distinct literal prefix: "/{orderNumber}" is the same pattern as "/{id}", which made every
    // GET /orders/{x} ambiguous.
    @GetMapping("/by-number/{orderNumber}")
    @PreAuthorize("hasAuthority('ORDER_READ')")
    public ResponseEntity<OrderResponse> getByOrderNumber(
            @PathVariable String orderNumber) {

        return ResponseEntity.ok(
                service.findByOrderNumber(orderNumber));
    }
}