package com.almanara.edms.document.template.dto;

import java.time.Instant;
import java.util.UUID;

public record TemplateVersionResponse(
        UUID id,
        UUID templateId,
        String templateName,
        Integer versionNumber,
        String status,
        String sourceType,
        String definition,
        String storageKey,
        String originalStorageKey,
        Instant publishedAt,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy,
        UUID signatureId,
        String signatureLabel
) {}