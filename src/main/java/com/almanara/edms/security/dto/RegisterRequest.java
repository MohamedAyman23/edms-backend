package com.almanara.edms.security.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
    @NotBlank @Size(min = 3, max = 50) String username,
    @NotBlank @Email @Size(max = 150) String email,
    @NotBlank @Size(min = 8) String password,
    @NotBlank @Size(max = 150) String fullName
) {}