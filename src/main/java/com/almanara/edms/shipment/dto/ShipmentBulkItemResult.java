package com.almanara.edms.shipment.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Outcome of one requested document type (spec 011 OUT).
 *
 * @param retryable       true only for transient database conflicts (see the OUT table)
 * @param documentId      null when no document is associated with the result
 * @param attempt         the document's generation attempt; null when there is no document
 * @param origin          null when no document is associated with the result
 * @param refreshed       true when a retry replaced the document's snapshot
 * @param ignoredOptions  names of a retry item's options that were not applied ({@code selections}, {@code format},
 *                        {@code runtimeValues}); never null
 * @param reason          a fixed, client-safe reason (no entity names or exception text); the full set of codes is
 *                        defined with the rejection cases of the orchestrator
 */
public record ShipmentBulkItemResult(
        UUID documentTypeId,
        String documentTypeCode,
        BulkItemOutcome outcome,
        boolean retryable,
        UUID documentId,
        String documentNumber,
        String documentStatus,
        Integer attempt,
        Instant createdAt,
        String createdBy,
        BulkOrigin origin,
        boolean refreshed,
        List<String> ignoredOptions,
        String reason) {

    public ShipmentBulkItemResult {
        ignoredOptions = ignoredOptions == null ? List.of() : List.copyOf(ignoredOptions);
    }
}
