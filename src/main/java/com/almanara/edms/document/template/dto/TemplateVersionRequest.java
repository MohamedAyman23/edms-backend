package com.almanara.edms.document.template.dto;

import com.almanara.edms.document.template.entity.TemplateVersion;
import jakarta.validation.constraints.NotNull;

public record TemplateVersionRequest(
    @NotNull TemplateVersion.SourceType sourceType,
    String definition,
    String storageKey
) {}