package com.almanara.edms.shipment.dto;

import java.util.UUID;

/**
 * Optional options of "retry every eligible failed document of a shipment" (spec 011 RETRY-ALL, DEC-15). They apply to
 * every document retried by the call. The original PDF and signature options of a document are not stored, so omitting
 * them does not reproduce them: an omitted option means {@code wantsPdf=false} and no signature.
 *
 * @param wantsPdf    also produce a PDF; null means false
 * @param signatureId a signature the requester owns; a signature the requester does not own rejects each item with
 *                    {@code SIGNATURE_NOT_OWNED}
 */
public record ShipmentBulkRetryFailedRequest(Boolean wantsPdf, UUID signatureId) {
}
