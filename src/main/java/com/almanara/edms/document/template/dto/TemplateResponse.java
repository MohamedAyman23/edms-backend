package com.almanara.edms.document.template.dto;

import java.time.Instant;
import java.util.UUID;

public record TemplateResponse(
    UUID id,
    UUID documentTypeId,
    String documentTypeCode,
    String name,
    String format,
    UUID publishedVersionId,
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}