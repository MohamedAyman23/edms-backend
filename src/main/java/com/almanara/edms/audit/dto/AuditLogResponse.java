package com.almanara.edms.audit.dto;

import java.time.Instant;
import java.util.UUID;

public record AuditLogResponse(
    UUID id,
    String entityType,
    String entityId,
    String action,
    String oldValue,
    String newValue,
    UUID userId,
    String userName,
    String ipAddress,
    Instant createdAt,
    String createdBy
) {}