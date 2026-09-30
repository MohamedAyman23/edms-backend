package com.almanara.edms.security.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Set;
import java.util.UUID;

public record UserRequest(
        @NotBlank @Size(min = 3, max = 50) String username,
        @NotBlank @Email @Size(max = 150) String email,
        // Required on create (enforced in UserService.create); optional on update,
        // where a blank/missing password keeps the current one.
        @Size(min = 8) String password,
        @NotBlank @Size(max = 150) String fullName,
        String userStatus,
        Set<UUID> roleIds) {
}