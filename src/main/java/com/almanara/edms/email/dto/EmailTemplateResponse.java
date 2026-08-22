package com.almanara.edms.email.dto;

import java.time.Instant;
import java.util.UUID;

public record EmailTemplateResponse(
    UUID id,
    String name,
    String subject,
    String body,
    String description,
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}