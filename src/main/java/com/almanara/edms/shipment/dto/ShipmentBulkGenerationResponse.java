package com.almanara.edms.shipment.dto;

import java.util.List;
import java.util.UUID;

/**
 * Result of a bulk generation request.
 *
 * @param items one result per requested type, in request order
 */
public record ShipmentBulkGenerationResponse(UUID shipmentId, List<ShipmentBulkItemResult> items) {
}
