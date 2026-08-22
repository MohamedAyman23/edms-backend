package com.almanara.edms.document.engine.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record UnifiedDocumentGenerationRequest(
    @NotNull UUID documentTypeId,
    String format,  // "PDF" or "EXCEL" – defaults to PDF
    @NotNull @Valid List<SelectionRequest> selections
) {}