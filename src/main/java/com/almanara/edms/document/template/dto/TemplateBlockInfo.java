package com.almanara.edms.document.template.dto;

import java.util.List;

/**
 * A run of contiguous rows on a sheet that all reference the same table —
 * the unit ExcelTemplateRenderer clones once per data row.
 */
public record TemplateBlockInfo(
    String sheetName,
    String tableName,
    int startRowIndex,   // 0-based, inclusive
    int endRowIndex,     // 0-based, inclusive
    List<String> fields
) {}