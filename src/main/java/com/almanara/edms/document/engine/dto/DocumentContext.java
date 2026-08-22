package com.almanara.edms.document.engine.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The complete data context for the template.
 * Includes the document metadata and all selected table data.
 */
public record DocumentContext(
    String documentNumber,
    String documentTypeCode,
    String documentTypeName,
    String status,
    String documentVersion,
    Instant generatedAt,
    Map<String, Object> metadata,   // extra info like generation date, user, etc.
    List<TableData> tables
) {}