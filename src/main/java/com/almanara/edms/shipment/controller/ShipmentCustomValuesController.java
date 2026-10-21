package com.almanara.edms.shipment.controller;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.shipment.service.ShipmentCustomValuesService;

import lombok.RequiredArgsConstructor;

/**
 * A shipment's custom values (spec 011 CV), a plain JSON object of strings like the runtime values of a document.
 * Reading needs {@code SHIPMENT_READ}; replacing needs {@code SHIPMENT_UPDATE}, like the shipment's other
 * sub-resources. Authorization runs before the shipment is looked up. The bounds are enforced by the service.
 */
@RestController
@RequestMapping("/api/v1/shipments/{shipmentId}/custom-values")
@RequiredArgsConstructor
public class ShipmentCustomValuesController {

    private final ShipmentCustomValuesService service;

    @GetMapping
    @PreAuthorize("hasAuthority('SHIPMENT_READ')")
    public ResponseEntity<Map<String, String>> get(@PathVariable UUID shipmentId) {
        return ResponseEntity.ok(service.get(shipmentId));
    }

    @PutMapping
    @PreAuthorize("hasAuthority('SHIPMENT_UPDATE')")
    public ResponseEntity<Map<String, String>> replace(@PathVariable UUID shipmentId,
            @RequestBody Map<String, String> values) {
        return ResponseEntity.ok(service.replace(shipmentId, values));
    }
}
