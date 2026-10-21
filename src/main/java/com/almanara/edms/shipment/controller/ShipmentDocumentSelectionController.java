package com.almanara.edms.shipment.controller;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.shipment.dto.ShipmentDocumentSelectionRequest;
import com.almanara.edms.shipment.dto.ShipmentDocumentSelectionResponse;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService.Caller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * A shipment's saved document-type selection (spec 011 SEL). Reading needs {@code SHIPMENT_READ}; changing or
 * resetting it needs {@code SHIPMENT_UPDATE}, like the shipment's other sub-resources. Authorization runs before the
 * shipment is looked up, so a caller without it cannot tell whether a shipment exists. The reason codes in the view
 * need {@code DOCUMENT_TYPE_READ} as well, and the response says whether this caller could generate documents now.
 */
@RestController
@RequestMapping("/api/v1/shipments/{shipmentId}/document-selection")
@RequiredArgsConstructor
public class ShipmentDocumentSelectionController {

    private final ShipmentDocumentSelectionService service;

    @GetMapping
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<ShipmentDocumentSelectionResponse> get(@PathVariable UUID shipmentId,
            Authentication authentication) {
        return ResponseEntity.ok(service.get(shipmentId, caller(authentication)));
    }

    @PutMapping
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE')")
    public ResponseEntity<ShipmentDocumentSelectionResponse> replace(@PathVariable UUID shipmentId,
            @Valid @RequestBody ShipmentDocumentSelectionRequest request, Authentication authentication) {
        return ResponseEntity.ok(service.replace(shipmentId, request.documentTypeIds(), caller(authentication)));
    }

    @DeleteMapping
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE')")
    public ResponseEntity<Void> reset(@PathVariable UUID shipmentId) {
        service.reset(shipmentId);
        return ResponseEntity.noContent().build();
    }

    private static Caller caller(Authentication authentication) {
        return new Caller(holds(authentication, "DOCUMENT_TYPE_READ"), holds(authentication, "DOCUMENT_GENERATE"));
    }

    private static boolean holds(Authentication authentication, String authority) {
        return authentication.getAuthorities().stream().anyMatch(a -> authority.equals(a.getAuthority()));
    }
}
