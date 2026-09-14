package com.almanara.edms.document.signature.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Public view of a signature. {@code imageUrl} is a resolved URL returned
 * by the storage layer and is what the frontend binds to {@code <img src>}.
 * this comments to help me understand the code better latter.
 * @Author: Mohamed Ayman
 */
public record SignatureResponse(
        UUID id,
        String label,
        String storageKey,
        String imageUrl,
        String mimeType,
        Long fileSize,
        boolean defaultSignature,
        String ownerUsername,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy
) {}