package com.almanara.edms.document.selection.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record DocumentSelectionRequest(
        @NotNull UUID generatedDocumentId,
        @NotBlank @Size(max = 100) String tableName,
        @NotNull List<UUID> rowIds,
        @NotNull List<String> fieldNames) {
}