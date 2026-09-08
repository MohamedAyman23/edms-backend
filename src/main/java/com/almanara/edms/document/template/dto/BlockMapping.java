package com.almanara.edms.document.template.dto;

import java.util.Map;

/**
 * Maps a repeating block's columns to database fields.
 *
 * Reused across two source types — the field names stay Excel-shaped, but
 * their meaning shifts for Word:
 * <ul>
 * <li><b>EXCEL:</b> {@code sheetName} is the literal sheet name;
 * {@code startRow}/{@code endRow} are the 0-based row range;
 * {@code columnMappings} keys are 0-based column indices.</li>
 * <li><b>WORD:</b> {@code sheetName} carries the 0-based table index (as a
 * string — Word tables aren't named); {@code startRow} is the 0-based
 * template row index within that table ({@code endRow} is unused since Word
 * blocks are a single template row, cloned at render time);
 * {@code columnMappings} keys are 0-based cell indices.</li>
 * </ul>
 */
public record BlockMapping(
        String blockId,
        String sheetName, // Excel: sheet name. Word: table index (as string).
        int startRow, // 0-based, inclusive
        int endRow, // 0-based, inclusive (Excel only — unused for Word)
        String tableName,
        Map<String, String> columnMappings // Excel: column index. Word: cell index. Both 0-based, as string keys.
) {
}