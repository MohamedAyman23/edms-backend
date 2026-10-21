package com.almanara.edms.shipment.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The complete new saved selection: 1-50 distinct active document type ids (distinctness is checked by the service). */
public record ShipmentDocumentSelectionRequest(
        @NotNull @Size(min = 1, max = 50) List<@NotNull UUID> documentTypeIds) {
}
