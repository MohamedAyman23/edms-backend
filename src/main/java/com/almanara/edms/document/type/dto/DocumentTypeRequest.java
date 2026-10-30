package com.almanara.edms.document.type.dto;

import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * The numbering fields are pass-throughs to the type's numbering configuration (spec 010 D3/Q4): an omitted or null
 * field leaves it unchanged, and a PUT never clears or deactivates it (use /api/v1/numbering/configurations).
 * {@code defaultTemplateId} is cleared when omitted.
 */
public record DocumentTypeRequest(
    @Size(max = 20) String code,  // optional – system will generate if null/blank
    @NotBlank @Size(max = 100) String name,
    @Size(max = 300) String description,
    @Size(max = 10) String numberingPrefix,
    @Size(max = 10) String numberingSuffix,
    @Min(1) @Max(20) Integer numberingPadding,
    @Min(1) Long numberingSequenceStart,
    String resetPolicy,  // NEVER, YEARLY, MONTHLY
    UUID defaultTemplateId,
    String numberingFormat  // COMPACT or DASHED (spec 015 FR-N13); omitted or blank keeps the stored one
) {
    /** The request as before spec 015, without a number format (it keeps the stored one). */
    public DocumentTypeRequest(String code, String name, String description, String numberingPrefix,
            String numberingSuffix, Integer numberingPadding, Long numberingSequenceStart, String resetPolicy,
            UUID defaultTemplateId) {
        this(code, name, description, numberingPrefix, numberingSuffix, numberingPadding, numberingSequenceStart,
                resetPolicy, defaultTemplateId, null);
    }
}
