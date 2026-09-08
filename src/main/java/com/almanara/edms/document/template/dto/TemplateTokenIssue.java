package com.almanara.edms.document.template.dto;

public record TemplateTokenIssue(
    String sheetName,
    String cellReference,
    String rawToken,
    String tableName,
    String fieldName,
    boolean valid,
    String message
) {}