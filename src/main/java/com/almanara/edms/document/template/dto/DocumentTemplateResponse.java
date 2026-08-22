package com.almanara.edms.document.template.dto;

import java.time.Instant;
import java.util.UUID;

public record DocumentTemplateResponse(
    UUID id,
    UUID documentTypeId,
    String documentTypeCode,
    String name,
    String description,
    String content,
    String templateVersion,
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}