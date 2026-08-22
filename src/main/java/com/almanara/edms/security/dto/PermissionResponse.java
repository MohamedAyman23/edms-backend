package com.almanara.edms.security.dto;

import java.time.Instant;
import java.util.UUID;

public record PermissionResponse(
    UUID id,
    String name,
    String description,
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}