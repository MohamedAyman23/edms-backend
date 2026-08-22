package com.almanara.edms.document.type.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DocumentTypeRequest(
    @Size(max = 20) String code,  // now optional – system will generate if null/blank
    @NotBlank @Size(max = 100) String name,
    @Size(max = 300) String description
) {}