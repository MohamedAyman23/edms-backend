package com.almanara.edms.document.type.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The complete new set of shipment default document types: 1-50 distinct active type ids. */
public record ShipmentDefaultsRequest(
        @NotNull @Size(min = 1, max = 50) List<@NotNull UUID> documentTypeIds) {
}
