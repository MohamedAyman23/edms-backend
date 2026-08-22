package com.almanara.edms.document.engine.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record SelectionRequest(
    @NotBlank String tableName,
    @NotNull List<UUID> rowIds,
    @NotNull List<String> fieldNames
) {}