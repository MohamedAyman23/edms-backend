package com.almanara.edms.document.selection.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DocumentSelectionResponse(
    UUID id,
    UUID generatedDocumentId,
    String tableName,
    List<UUID> rowIds,
    List<String> fieldNames,
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}