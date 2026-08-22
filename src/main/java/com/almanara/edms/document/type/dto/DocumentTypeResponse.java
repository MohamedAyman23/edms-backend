package com.almanara.edms.document.type.dto;

import java.time.Instant;
import java.util.UUID;

public record DocumentTypeResponse(
    UUID id,
    String code,
    String name,
    String description,
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}