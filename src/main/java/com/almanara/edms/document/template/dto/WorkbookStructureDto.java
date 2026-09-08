package com.almanara.edms.document.template.dto;

import java.util.List;

public record WorkbookStructureDto(
        List<SheetStructureDto> sheets
) {
}