package com.almanara.edms.shipment.dto;

import java.util.List;
import java.util.UUID;

/**
 * The document types a bulk request with no {@code items} would use for a shipment (spec 011 SEL): the saved rows
 * ({@code source} {@code SAVED}) else the flagged defaults ({@code DEFAULTS}), as ids in code order, inactive types
 * included so the caller can report them rejected. Ids only: no entity, readiness or authorization information.
 */
public record EffectiveSelection(String source, List<UUID> documentTypeIds) {
}
