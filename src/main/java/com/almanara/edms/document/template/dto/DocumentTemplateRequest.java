package com.almanara.edms.document.template.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record DocumentTemplateRequest(
    @NotNull UUID documentTypeId,
    @NotBlank @Size(max = 100) String name,
    @Size(max = 300) String description,
    @NotBlank String content
) {}