package com.almanara.edms.finance.expensecategory.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ExpenseCategoryResponse(
        UUID id,
        String code,
        String name,
        String description,
        BigDecimal defaultVatRate,
        Integer sortOrder,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy
) {}