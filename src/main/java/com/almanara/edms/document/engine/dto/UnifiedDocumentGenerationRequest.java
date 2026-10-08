package com.almanara.edms.document.engine.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record UnifiedDocumentGenerationRequest(
        @NotNull UUID documentTypeId,
        /**
         * The TEMPLATE format to look up — "EXCEL" or "WORD". (PDF is
         * derived from one of those two; there is no PDF template.)
         */
        String format,
        @NotNull @Valid List<SelectionRequest> selections,
        /** Optional — keys match textIds mapped as RuntimeMapping. */
        Map<String, String> runtimeValues,

        /**
         * When true, the rendered Excel/Word is converted to PDF before
         * upload. Overrides the download-format choice made by the user.
         * Ignored when format == "PDF" (which is no longer accepted as a
         * template format anyway).
         */
        boolean wantsPdf,

        /**
         * Optional per-generation override. When null, the signature already
         * pinned on the template version is used (or no signature if the
         * template has none).
         */
        UUID signatureId,

        /**
         * Optional parent shipment. A synced document resolves shipment data
         * (shipment, its containers and related parties) through it; the
         * explicit selections add to, and take precedence over, that data.
         */
        UUID shipmentId
) {}