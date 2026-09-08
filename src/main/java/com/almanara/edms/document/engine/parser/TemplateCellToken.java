package com.almanara.edms.document.engine.parser;

/**
 * A record representing a template cell token in the Excel workbook.
 */
public record TemplateCellToken(
    String sheetName,
    int rowIndex,
    int colIndex,
    String rawToken,
    String tableName,
    String fieldName,
    boolean soleCellContent
) {}