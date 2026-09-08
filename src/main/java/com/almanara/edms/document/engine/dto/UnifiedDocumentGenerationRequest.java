package com.almanara.edms.document.engine.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record UnifiedDocumentGenerationRequest(
    @NotNull UUID documentTypeId,
    String format,
    @NotNull @Valid List<SelectionRequest> selections,
    Map<String, String> runtimeValues   // optional — keys match textIds mapped as RuntimeMapping
) {}