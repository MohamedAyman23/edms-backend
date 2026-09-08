package com.almanara.edms.document.template.dto;

/**
 * Grid dimensions for one Word table (0-based index into
 * {@code XWPFDocument.getTables()}), used by the UI Mapper to render the
 * table as a clickable grid of cells — blank or not.
 */
public record WordTableInfo(
        int tableIndex,
        int rowCount,
        int columnCount
) {}