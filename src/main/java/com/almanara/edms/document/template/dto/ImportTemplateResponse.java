package com.almanara.edms.document.template.dto;

public record ImportTemplateResponse(
    TemplateVersionResponse version,
    TemplateValidationResult validation
) {}