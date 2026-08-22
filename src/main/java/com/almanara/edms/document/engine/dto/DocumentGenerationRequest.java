package com.almanara.edms.document.engine.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record DocumentGenerationRequest(
    @NotNull UUID documentId,
    String format  // "PDF" or "EXCEL" – defaults to PDF
) {}