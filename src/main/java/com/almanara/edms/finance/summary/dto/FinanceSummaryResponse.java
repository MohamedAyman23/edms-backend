package com.almanara.edms.finance.summary.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Response for GET /api/v1/finance/summary. All money values are
 * in {@code baseCurrency}. The frontend does no FX math — it
 * formats these numbers directly.
 */
public record FinanceSummaryResponse(
        UUID id,
        String baseCurrency,

        BigDecimal outstandingReceivablesBase,
        BigDecimal upcomingPayablesBase,
        BigDecimal cashInTransitBase,

        BigDecimal receivables0To30Base,
        BigDecimal receivables31To60Base,
        BigDecimal receivables61To90Base,
        BigDecimal receivables90PlusBase,

        Instant lastRecalculatedAt
) {}