package com.almanara.edms.security.dto;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record RoleResponse(
    UUID id,
    String name,
    String description,
    Set<PermissionResponse> permissions,
    boolean hrAssignable,          // Indicates if the role can be assigned by HR
    String systemKey,              // Stable system-role identity; null for a custom role
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}