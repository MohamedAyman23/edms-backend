package com.almanara.edms.document.generated.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;
import java.util.Map;

public record GeneratedDocumentRequest(
    @Size(max = 50) String documentNumber,
    @NotNull UUID documentTypeId,
    String status,
    @Size(max = 255) String fileName,
    @Size(max = 500) String storageKey,
    Long fileSize,
    @Size(max = 100) String mimeType,
    @Size(max = 10) String format,
    Map<String, String> runtimeValues,
    /** Optional parent shipment. */
    UUID shipmentId
) {}