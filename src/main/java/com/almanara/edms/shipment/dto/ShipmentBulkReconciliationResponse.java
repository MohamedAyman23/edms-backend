package com.almanara.edms.shipment.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Reconciliation view of a shipment's bulk-generated (and other) documents (spec 011 REC). Read-only; one item per
 * document type that has a relevant document.
 *
 * @param generatedAt when this view was read
 * @param items       the order is not specified
 */
public record ShipmentBulkReconciliationResponse(UUID shipmentId, Instant generatedAt, List<Item> items) {

    public ShipmentBulkReconciliationResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /**
     * The most relevant document of one type.
     *
     * @param failed           {@code generationStatus == FAILED}
     * @param failureReason    present only when {@code failed}: a fixed, generic message, never the stored error
     * @param documentsOfType  how many active, non-cancelled documents of the type the shipment has
     */
    public record Item(
            UUID documentTypeId,
            UUID documentId,
            String documentNumber,
            String documentStatus,
            String generationStatus,
            int attempt,
            BulkOrigin origin,
            Instant createdAt,
            String createdBy,
            boolean failed,
            @JsonInclude(JsonInclude.Include.NON_NULL) String failureReason,
            int documentsOfType) {
    }
}
