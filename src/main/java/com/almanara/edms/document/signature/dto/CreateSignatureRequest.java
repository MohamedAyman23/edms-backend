package com.almanara.edms.document.signature.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.web.multipart.MultipartFile;

/**
 * Bound from multipart/form-data via {@code @ModelAttribute}.
 *
 * Spring binds each form field by name to the matching record component:
 *   label             ← "label"                     (text, required)
 *   defaultSignature  ← "defaultSignature"          (text, optional, "true"/"false")
 *   file              ← "file"                      (file part, required)
 *
 * Both UI tabs (Upload Image + Draw Signature) POST the exact same shape.
 * The draw tab sends a canvas.toBlob('image/png') result as {@code file}.
 */
public record CreateSignatureRequest(

        @NotBlank
        @Size(max = 100)
        String label,

        Boolean defaultSignature,

        @NotNull
        MultipartFile file
) {}