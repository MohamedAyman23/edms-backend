package com.almanara.edms.document.type.dto;

import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * PUT replaces the type: {@code numberingPrefix}, {@code numberingSuffix} and {@code defaultTemplateId}
 * are cleared when omitted. {@code numberingPadding}, {@code numberingSequenceStart} and
 * {@code resetPolicy} keep their current value when omitted.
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
    UUID defaultTemplateId
) {}
