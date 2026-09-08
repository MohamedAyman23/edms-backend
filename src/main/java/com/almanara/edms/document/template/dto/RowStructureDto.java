package com.almanara.edms.document.template.dto;

import java.util.List;

public record RowStructureDto(
        int rowIndex,
        short height,
        boolean hidden,
        List<CellStructureDto> cells
) {
}