package com.almanara.edms.document.signature.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Rename only — the image itself is immutable once uploaded. If a user
 * wants a different image they delete and re-upload; this keeps historical
 * generated documents that already have the old image stamped from
 * silently changing.
 */
public record UpdateSignatureRequest(

        @NotBlank
        @Size(max = 100)
        String label
) {}