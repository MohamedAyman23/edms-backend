package com.almanara.edms.settings.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SystemSettingRequest(
    @NotBlank @Size(max = 100) String key,
    String value,
    @Size(max = 300) String description
) {}