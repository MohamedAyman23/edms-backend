package com.almanara.edms.finance.settings.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Update payload for finance settings. Partial updates are not
 * supported — the frontend always sends the full object on save.
 */
public record FinanceSettingsRequest(
        @NotBlank @Size(min = 3, max = 3) String baseCurrency,

        @Min(1) @Max(12) Integer fiscalYearStartMonth,

        /** Nullable. 0-100 if provided. */
        BigDecimal defaultVatRate,

        /** Nullable. 0 or more days if provided. */
        @Min(0) Integer defaultPaymentTermsDays
) {}