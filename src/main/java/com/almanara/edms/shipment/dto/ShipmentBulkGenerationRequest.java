package com.almanara.edms.shipment.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Bulk generation request (spec 011 API).
 *
 * @param items 1-50 items with distinct document types; absent means the saved selection, else the defaults
 */
public record ShipmentBulkGenerationRequest(
        @Size(min = 1, max = 50) @DistinctDocumentTypes List<@NotNull @Valid ShipmentBulkItemRequest> items) {
}
