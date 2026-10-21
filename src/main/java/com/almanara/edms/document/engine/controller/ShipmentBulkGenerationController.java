package com.almanara.edms.document.engine.controller;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.common.dto.ApiError;
import com.almanara.edms.document.engine.service.BulkRequestLimiter;
import com.almanara.edms.document.engine.service.ShipmentBulkGenerationService;
import com.almanara.edms.document.selection.ShipmentGenerationAccess;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Bulk document generation for a shipment (spec 011 US4). Deliberately not transactional: each item runs in its own
 * transaction inside {@link ShipmentBulkGenerationService}.
 * <p>
 * Order: method security ({@code DOCUMENT_GENERATE} and {@code SHIPMENT_READ}, before the shipment is looked up, so
 * the 403 is the same for existing and unknown ids) -&gt; strict table check, which also answers 404 for a missing or
 * inactive shipment -&gt; the bulk request limit (503 with {@code Retry-After} when no permit is free, DEC-08b)
 * -&gt; the orchestrator. Spring validates the request body before method security runs.
 */
@RestController
@RequestMapping("/api/v1/shipments/{shipmentId}/bulk-document-generation")
@RequiredArgsConstructor
public class ShipmentBulkGenerationController {

    private static final String FORBIDDEN_MESSAGE = "You do not have permission to perform this action";
    private static final String BUSY_MESSAGE = "Too many bulk document requests are running; retry later";

    private final ShipmentBulkGenerationService service;
    private final ShipmentGenerationAccess access;
    private final BulkRequestLimiter limiter;

    @PostMapping
    @PreAuthorize("hasAuthority('DOCUMENT_GENERATE') and hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<?> generate(@PathVariable UUID shipmentId,
            @Valid @RequestBody ShipmentBulkGenerationRequest request, HttpServletRequest http) {
        List<String> missing = access.missingReadAuthorities(shipmentId);
        if (!missing.isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiError.of(HttpStatus.FORBIDDEN.value(),
                    HttpStatus.FORBIDDEN.getReasonPhrase(), FORBIDDEN_MESSAGE, http.getRequestURI(), missing));
        }
        Optional<BulkRequestLimiter.Permit> permit = limiter.tryAcquire();
        if (permit.isEmpty()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(BulkRequestLimiter.RETRY_AFTER_SECONDS))
                    .body(ApiError.of(HttpStatus.SERVICE_UNAVAILABLE.value(),
                            HttpStatus.SERVICE_UNAVAILABLE.getReasonPhrase(), BUSY_MESSAGE, http.getRequestURI()));
        }
        ShipmentBulkGenerationResponse response;
        try (BulkRequestLimiter.Permit held = permit.get()) {
            response = service.generate(shipmentId, request);
        }
        boolean queued = response.items().stream()
                .anyMatch(i -> i.outcome() == BulkItemOutcome.QUEUED || i.outcome() == BulkItemOutcome.REQUEUED);
        return ResponseEntity.status(queued ? HttpStatus.ACCEPTED : HttpStatus.OK).body(response);
    }
}
