package com.almanara.edms.document.template.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record TemplateMappingRequest(
        @NotBlank String fileId,
        @NotBlank String type,
        @NotBlank String name,
        @NotNull UUID documentTypeId,
        @NotBlank String format,
        Map<String, String> mappings,
        Map<String, String> locationMap,
        List<BlockMapping> blockMappings,
        Map<String, CollectionMapping> collectionMappings,
        Map<String, RuntimeMapping> runtimeMappings,

        /**
         * Which signature to stamp on documents generated from this version.
         * Nullable — leave blank for "no signature". When null, the UI
         * Mapper still writes a {{signature}} token at the detected anchor
         * so the user can enable a signature later without re-uploading
         * the template.
         */
        UUID signatureId,

        /**
         * Optional override for the token's location. When null, the
         * backend auto-detects the "Authorized Signature" label
         * ({@code SignatureAnchorDetector}). Supply this only when the
         * template uses a non-standard signature block.
         *
         * Excel: "SheetName!A1"
         * Word:  "P:12"  or  "TBL:0:R:2:C:1:P:0"
         */
        String signatureLocation
) {}