package com.almanara.edms.email.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record EmailTemplateRequest(
    @NotBlank @Size(max = 50) String name,
    @NotBlank @Size(max = 255) String subject,
    @NotBlank String body,
    @Size(max = 300) String description
) {}