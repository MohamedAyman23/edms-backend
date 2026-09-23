package com.almanara.edms.finance.settings.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FinanceSettingsResponse(
        UUID id,
        String baseCurrency,
        Integer fiscalYearStartMonth,
        BigDecimal defaultVatRate,
        Integer defaultPaymentTermsDays,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy
) {}