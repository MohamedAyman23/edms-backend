package com.almanara.edms.finance.expensecategory.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Create/update payload for an expense category.
 *
 * {@code code} is OPTIONAL. When null or blank on create, the service
 * generates a sequential EXPCAT-NNN code via SequenceNumberService.
 * On update, code is immutable.
 */
public record ExpenseCategoryRequest(
        @Size(max = 20) String code,
        @NotBlank @Size(max = 150) String name,
        @Size(max = 500) String description,
        BigDecimal defaultVatRate,
        Integer sortOrder
) {}