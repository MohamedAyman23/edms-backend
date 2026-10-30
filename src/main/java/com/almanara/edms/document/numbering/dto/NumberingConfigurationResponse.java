package com.almanara.edms.document.numbering.dto;

import java.time.Instant;
import java.util.UUID;

public record NumberingConfigurationResponse(
    UUID id,
    UUID documentTypeId,
    String documentTypeCode,
    String prefix,
    String suffix,
    Long sequenceStart,
    Long currentSequence,
    Integer padding,
    String resetPolicy,
    String numberFormat,
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}