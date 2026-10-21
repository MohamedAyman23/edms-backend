package com.almanara.edms.document.type.dto;

import java.util.UUID;

/**
 * One shipment default document type as returned to a caller. The runtime type decides how much the caller sees:
 * {@link ShipmentDefaultDetail} for a holder of {@code DOCUMENT_TYPE_READ}, {@link ShipmentDefaultSummary} otherwise.
 */
public sealed interface ShipmentDefaultView permits ShipmentDefaultSummary, ShipmentDefaultDetail {

    UUID id();

    String code();

    String name();

    boolean ready();
}
