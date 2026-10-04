package com.almanara.edms.document.engine.dto;

import java.io.Serializable;
import java.util.UUID;

/**
 * A message representing a document generation request.
 */
public record DocumentGenerationMessage(
        UUID messageId,
        UUID outboxId,
        UUID documentId,
        String format,          // "EXCEL" | "WORD" | "PDF"
        String userId,
        /**
         * When true, the rendered Excel/Word is converted to PDF before
         * upload. Overrides the download-format choice made by the user.
         * Ignored when format == "PDF" (which is no longer accepted as a
         * template format anyway).
         */
        boolean wantsPdf,       // export as PDF even if template is Excel/Word
        UUID signatureId,       // optional override; null = use template's signature
        /**
         * The generation attempt this message was queued for: the document's {@code generationAttempts} when it was
         * queued. A delivery whose attempt is no longer the document's current one is stale and does nothing.
         * A payload written before attempts existed has none and reads as 0, like the counter of a document from
         * that time (boxed so that a missing value is not a deserialization error).
         */
        Integer attempt
) implements Serializable {

    public DocumentGenerationMessage {
        attempt = attempt == null ? 0 : attempt;
    }
}