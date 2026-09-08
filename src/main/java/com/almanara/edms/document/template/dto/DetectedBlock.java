package com.almanara.edms.document.template.dto;

import java.util.List;

/**
 * Represents a detected repeating block in an Excel template.
 * Contains the sheet name, row range, and sample values from the first row.
 */
public record DetectedBlock(
        String blockId,
        String sheetName,
        int startRow,        // 0-based, inclusive
        int endRow,          // 0-based, inclusive
        List<String> columnSamples   // sample values from the first row of the block
) {}