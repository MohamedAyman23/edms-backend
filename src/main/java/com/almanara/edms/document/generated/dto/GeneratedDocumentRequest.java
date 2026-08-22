package com.almanara.edms.document.generated.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record GeneratedDocumentRequest(
    @Size(max = 50)
    String documentNumber,  // Optional – auto-generated

    @NotNull
    UUID documentTypeId,

    // NOTE: ignored by GeneratedDocumentMapper on both create and update.
    // Status can only change via PATCH /{id}/status, which validates state
    // transitions (see GeneratedDocumentService.changeStatus /
    // validateStatusTransition). This field is kept only so existing
    // clients that still send it don't fail request validation — it is
    // safe to remove from clients entirely.
    String status,

    @Size(max = 255)
    String fileName,  // Optional – auto-generated

    @Size(max = 500)
    String storageKey,  // Optional – auto-generated

    Long fileSize,

    @Size(max = 100)
    String mimeType
) {}