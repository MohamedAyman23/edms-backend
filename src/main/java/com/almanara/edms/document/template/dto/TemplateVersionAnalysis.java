package com.almanara.edms.document.template.dto;

import java.util.List;

/** What is inside a stored template file: its sheets, every non-blank cell, and how the tokens validate. */
public record TemplateVersionAnalysis(
        String type,                    // EXCEL or WORD
        List<SheetInfo> sheets,         // EXCEL only
        List<TemplateCell> cells,
        TemplateValidationResult validation) {

    /** One non-blank cell (Excel "Sheet!B4") or paragraph (Word); {@code token} is true if it holds a {{...}}. */
    public record TemplateCell(String location, String text, boolean token) {}
}
