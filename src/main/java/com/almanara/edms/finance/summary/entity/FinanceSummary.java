package com.almanara.edms.finance.summary.entity;

import java.math.BigDecimal;
import java.time.Instant;

import com.almanara.edms.common.entity.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Pre-computed finance dashboard metrics. Single row today (one
 * per tenant when SaaS lands).
 *
 * Read by the dashboard instead of running SUM over payments and
 * financial_documents on every page load. Refreshed by
 * FinanceSummaryService.recalculate(), which runs after a new financial
 * document is recorded and on the manual POST /recalculate endpoint.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "finance_summary")
public class FinanceSummary extends BaseEntity {

    @Column(name = "base_currency", nullable = false, length = 3)
    private String baseCurrency = "USD";

    @Column(name = "outstanding_receivables_base", nullable = false, precision = 19, scale = 4)
    private BigDecimal outstandingReceivablesBase = BigDecimal.ZERO;

    @Column(name = "upcoming_payables_base", nullable = false, precision = 19, scale = 4)
    private BigDecimal upcomingPayablesBase = BigDecimal.ZERO;

    @Column(name = "cash_in_transit_base", nullable = false, precision = 19, scale = 4)
    private BigDecimal cashInTransitBase = BigDecimal.ZERO;

    @Column(name = "receivables_0_30_base", nullable = false, precision = 19, scale = 4)
    private BigDecimal receivables0To30Base = BigDecimal.ZERO;

    @Column(name = "receivables_31_60_base", nullable = false, precision = 19, scale = 4)
    private BigDecimal receivables31To60Base = BigDecimal.ZERO;

    @Column(name = "receivables_61_90_base", nullable = false, precision = 19, scale = 4)
    private BigDecimal receivables61To90Base = BigDecimal.ZERO;

    @Column(name = "receivables_90_plus_base", nullable = false, precision = 19, scale = 4)
    private BigDecimal receivables90PlusBase = BigDecimal.ZERO;

    @Column(name = "last_recalculated_at", nullable = false)
    private Instant lastRecalculatedAt = Instant.now();
}