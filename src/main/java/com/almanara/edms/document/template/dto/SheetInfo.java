package com.almanara.edms.document.template.dto;

/**
 * Grid dimensions for one Excel sheet, used by the UI Mapper to render the
 * ENTIRE sheet as a clickable grid — not just the cells that already
 * contain text. {@code rowCount}/{@code columnCount} include a small pad
 * beyond the file's actual used range (see
 * TemplateMappingService.GRID_PADDING_*) so the user also has some
 * genuinely blank rows/columns available to map into.
 */
public record SheetInfo(
        String sheetName,
        int rowCount,
        int columnCount
) {}