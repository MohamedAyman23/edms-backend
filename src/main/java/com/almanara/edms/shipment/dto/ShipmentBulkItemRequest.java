package com.almanara.edms.shipment.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.almanara.edms.document.engine.dto.SelectionRequest;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * One document type to generate for a shipment (spec 011 API). Everything but the type is optional; a retry item
 * ignores {@code selections}, {@code format} and {@code runtimeValues} and reports that.
 *
 * @param format        template format, "EXCEL" or "WORD"
 * @param wantsPdf      export the rendered Excel/Word as PDF; omitted or null means false, so the accessor is never
 *                      null (Jackson 3 refuses a missing value for a primitive)
 * @param signatureId   optional per-generation signature override; must belong to the requester
 * @param runtimeValues overlaid on the shipment's custom values
 * @param selections    optional explicit data selections
 */
public record ShipmentBulkItemRequest(
        @NotNull UUID documentTypeId,
        @Size(max = 10) String format,
        Boolean wantsPdf,
        UUID signatureId,
        Map<String, String> runtimeValues,
        List<@Valid SelectionRequest> selections) {

    public ShipmentBulkItemRequest {
        if (wantsPdf == null) {
            wantsPdf = Boolean.FALSE;
        }
    }
}
