package com.almanara.edms.security.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Set;
import java.util.UUID;

public record RoleRequest(
    @NotBlank @Size(max = 50) String name,
    @Size(max = 300) String description,
    Set<UUID> permissionIds,
    Boolean hrAssignable // Optional field to indicate if the role is assignable by HR
) {}