package com.almanara.edms.document.engine.dto;

import java.util.UUID;

/**
 * Optional generation options for a requeue. The original request's options are not stored on the document, so the
 * caller supplies them again; both default to "none".
 *
 * @param wantsPdf    export the rendered Excel/Word as PDF
 * @param signatureId optional per-generation signature override; must belong to the requester
 */
public record RequeueGenerationRequest(boolean wantsPdf, UUID signatureId) {
}
