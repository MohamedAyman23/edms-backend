package com.almanara.edms.hr.position.dto;

import java.time.Instant;
import java.util.UUID;

public record PositionResponse(
        UUID id,
        String code,
        String name,
        String description,
        String grade,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy
) {}