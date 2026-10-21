package com.almanara.edms.shipment.dto;

import java.util.List;

import com.almanara.edms.document.type.dto.ShipmentDefaultView;

/**
 * A shipment's document-type selection with what the caller may see of it (spec 011 SEL, AUTH-3).
 *
 * @param source              {@code SAVED} (the shipment's own rows) or {@code DEFAULTS} (the current defaults, not
 *                            persisted)
 * @param documentTypes       per type {@code id}, {@code code}, {@code name}, {@code ready}; the reason and published
 *                            formats only for a caller who also holds {@code DOCUMENT_TYPE_READ}
 * @param generationAllowed   true only when the caller holds {@code DOCUMENT_GENERATE} and none of the read
 *                            authorities of the tables the shipment contributes is missing
 * @param missingAuthorities  the authority names behind a false {@code generationAllowed}, sorted, names only
 */
public record ShipmentDocumentSelectionResponse(String source, List<ShipmentDefaultView> documentTypes,
        boolean generationAllowed, List<String> missingAuthorities) {
}
