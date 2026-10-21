package com.almanara.edms.document.engine.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.document.engine.service.ShipmentBulkReconciliationService;
import com.almanara.edms.shipment.dto.ShipmentBulkReconciliationResponse;

import lombok.RequiredArgsConstructor;

/**
 * Reconciliation view for bulk document generation (spec 011 REC): lookup only, never creates, queues or requeues.
 * Both authorities are checked by method security before the shipment is looked up, so the 403 is the same for an
 * existing and an unknown id. Not transactional here and never cached.
 */
@RestController
@RequestMapping("/api/v1/shipments/{shipmentId}/bulk-document-generation")
@RequiredArgsConstructor
public class ShipmentBulkReconciliationController {

    private final ShipmentBulkReconciliationService service;

    @GetMapping
    @PreAuthorize("hasAuthority('SHIPMENT_READ') and hasAuthority('DOCUMENT_READ')")
    public ResponseEntity<ShipmentBulkReconciliationResponse> reconcile(@PathVariable UUID shipmentId,
            @RequestParam(name = "documentTypeId", required = false) List<UUID> documentTypeIds) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.reconcile(shipmentId,
                documentTypeIds));
    }
}
