package com.almanara.edms.settings.dto;

import java.time.Instant;
import java.util.UUID;

public record SystemSettingResponse(
    UUID id,
    String key,
    String value,
    String description,
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}