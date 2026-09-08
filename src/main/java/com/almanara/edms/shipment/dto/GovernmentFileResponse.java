package com.almanara.edms.shipment.dto;

import java.time.Instant;
import java.util.UUID;

public record GovernmentFileResponse(
        UUID id,
        UUID shipmentId,
        String fileName,
        String fileType,
        String mimeType,
        Long fileSize,
        String description,
        String downloadUrl,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy
) {}