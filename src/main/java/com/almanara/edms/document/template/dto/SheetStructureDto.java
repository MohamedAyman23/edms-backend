package com.almanara.edms.document.template.dto;

import java.util.List;

public record SheetStructureDto(
        String name,
        int rowCount,
        int columnCount,
        List<RowStructureDto> rows,
        List<MergedRegionDto> mergedRegions
) {
}