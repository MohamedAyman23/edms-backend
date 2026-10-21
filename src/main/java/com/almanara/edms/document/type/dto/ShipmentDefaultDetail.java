package com.almanara.edms.document.type.dto;

import java.util.List;
import java.util.UUID;

/**
 * Full readiness for a holder of {@code DOCUMENT_TYPE_READ}. {@code reason} is null when the type is ready, otherwise
 * {@code TYPE_INACTIVE}, {@code NO_TEMPLATE} or {@code NUMBERING_INACTIVE}.
 */
public record ShipmentDefaultDetail(UUID id, String code, String name, boolean ready, String reason,
        List<String> publishedFormats) implements ShipmentDefaultView {
}
