package com.almanara.edms.audit.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record AuditLogRequest(
    @NotBlank @Size(max = 50) String entityType,
    @NotBlank @Size(max = 50) String entityId,
    @NotBlank @Size(max = 50) String action,
    String oldValue,
    String newValue,
    UUID userId,
    @Size(max = 100) String userName,
    @Size(max = 45) String ipAddress
) {}