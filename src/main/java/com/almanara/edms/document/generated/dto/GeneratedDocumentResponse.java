package com.almanara.edms.document.generated.dto;

import java.time.Instant;
import java.util.UUID;

public record GeneratedDocumentResponse(
                UUID id,
                String documentNumber,
                UUID documentTypeId,
                String documentTypeCode,
                String documentTypeName,
                UUID templateVersionId,
                UUID shipmentId,
                String shipmentNumber,
                String status,
                String fileName,
                String storageKey,
                Long fileSize,
                String mimeType,
                String documentVersion,
                boolean synced,
                java.util.Map<String, String> runtimeValues,
                boolean active,
                Instant createdAt,
                Instant updatedAt,
                String createdBy,
                String updatedBy,
                // Spec 015 FR-F07 (D15-11): the user-facing file name, {documentNumber}.{extension}; read-only.
                String downloadFileName) {
}