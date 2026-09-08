package com.almanara.edms.document.template.dto;

import java.util.List;

/**
 * Response from the upload-and-analyze endpoint.
 *
 * {@code detectedTexts} is a convenience: existing non-blank cell/field
 * values the file already contains, offered as pre-filled hints. It is
 * NOT the set of things the user is limited to mapping — {@code sheets}
 * (Excel) and {@code wordLayout} (Word) describe the full grid so the UI
 * can let the user click ANY cell, blank or not, pick a table from
 * {@code availableTables}, then a field, and have that written as a
 * placeholder at that exact location (see
 * TemplateMappingService#createFromMapping).
 */
public record AnalyzeResponse(
        String fileId,
        String type,                    // "EXCEL", "PDF", or "WORD"
        List<DetectedText> detectedTexts,
        List<DetectedBlock> detectedBlocks,
        List<AvailableTable> availableTables,
        List<SheetInfo> sheets,         // EXCEL only — empty for PDF/WORD
        WordLayoutInfo wordLayout       // WORD only — null for EXCEL/PDF
) {}