package com.almanara.edms.document.template.dto;

/**
 * Response for the create-from-mapping endpoint.
 * Includes the created DRAFT TemplateVersion and the validation result
 * of the modified file (after placeholders were injected).
 */
public record CreateFromMappingResponse(
        TemplateVersionResponse version,
        TemplateValidationResult validation
) {}