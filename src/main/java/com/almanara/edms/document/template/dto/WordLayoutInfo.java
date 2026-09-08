package com.almanara.edms.document.template.dto;

import java.util.List;

/**
 * Layout of a Word document for the UI Mapper: how many body paragraphs
 * exist outside any table (so the UI can offer "P:0".."P:N-1" as clickable
 * targets) and the dimensions of every table in the document.
 */
public record WordLayoutInfo(
        int paragraphCount,
        List<WordTableInfo> tables
) {}