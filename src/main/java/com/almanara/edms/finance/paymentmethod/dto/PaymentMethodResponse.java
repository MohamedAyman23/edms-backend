package com.almanara.edms.finance.paymentmethod.dto;

import java.time.Instant;
import java.util.UUID;

public record PaymentMethodResponse(
        UUID id,
        String code,
        String name,
        String description,
        boolean requiresReference,
        Integer sortOrder,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy
) {}