package com.almanara.edms.document.type.dto;

import java.util.UUID;

/** Exactly what a caller without {@code DOCUMENT_TYPE_READ} may see: no template or numbering information. */
public record ShipmentDefaultSummary(UUID id, String code, String name, boolean ready) implements ShipmentDefaultView {
}
