package com.almanara.edms.document.template.dto;

/**
 * A record representing a collection mapping.
 */
public record CollectionMapping(
    String tableName,
    String fieldName,
    String delimiter,   // e.g., "\n", ", "
    String prefix,      // optional
    String suffix       // optional
) {}
