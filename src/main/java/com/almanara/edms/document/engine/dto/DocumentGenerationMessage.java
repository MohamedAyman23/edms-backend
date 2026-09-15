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
        UUID signatureId        // optional override; null = use template's signature
) implements Serializable {}