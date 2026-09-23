package com.almanara.edms.finance.settings.entity;

import java.math.BigDecimal;

import com.almanara.edms.common.entity.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Tenant-level finance configuration. SINGLE ROW — read via
 * FinanceSettingsService.get(), updated via .update().
 *
 * The row is seeded by the V10 migration; it should always exist.
 * Deleting it is not supported — there is no scenario in which a
 * running system has no finance settings.
 *
 * When the SaaS layer lands, this table gets a tenant_id column
 * with a UNIQUE constraint, making it exactly one row per tenant.
 * Nothing about the Java code changes — the service just queries
 * for the current tenant's row instead of "the row".
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "finance_settings")
public class FinanceSettings extends BaseEntity {

    /**
     * The currency all cross-currency reporting converts to.
     * Every dashboard total and aging report is expressed in this
     * currency, converting payments/expenses via their stored
     * base_amount.
     */
    @Column(name = "base_currency", nullable = false, length = 3)
    private String baseCurrency = "EGP";

    /**
     * 1 = January. Gulf companies commonly use 7 (July).
     */
    @Column(name = "fiscal_year_start_month", nullable = false)
    private Integer fiscalYearStartMonth = 1;

    /**
     * Prefills VAT on new expenses and invoices. Null means the
     * user enters it every time.
     */
    @Column(name = "default_vat_rate", precision = 5, scale = 2)
    private BigDecimal defaultVatRate;

    /**
     * Prefills payment terms on new invoices. Null means the user
     * picks each time. 30 = Net 30, 0 = due on receipt.
     */
    @Column(name = "default_payment_terms_days")
    private Integer defaultPaymentTermsDays;
}