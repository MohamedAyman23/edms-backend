package com.almanara.edms.security.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PermissionRequest(
    @NotBlank @Size(max = 100) String name,
    @Size(max = 300) String description
) {}