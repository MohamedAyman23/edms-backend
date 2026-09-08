package com.almanara.edms.document.template.dto;

public record CreateTemplateWithVersionResponse(
    TemplateResponse template,
    TemplateVersionResponse version
) {}