package com.almanara.edms.document.type.dto;

import java.time.Instant;
import java.util.UUID;

public record DocumentTypeResponse(
    UUID id,
    String code,
    String name,
    String description,
    String numberingPrefix,
    String numberingSuffix,
    Integer numberingPadding,
    Long numberingSequenceStart,
    String resetPolicy,
    UUID defaultTemplateId,
    String defaultTemplateName,
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}
