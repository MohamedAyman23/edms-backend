package com.almanara.edms.finance.settings.service;

/**
 * Implemented for every table that stores base-currency amounts (base_amount): financial documents,
 * payments, expenses (see FinanceMoneyRecordProbes). FinanceSettingsService refuses to change the base
 * currency while ANY probe reports records, because stored amounts are never converted and would be
 * silently relabelled. Records in their own currency (e.g. orders) are not affected and need no probe.
 *
 * The guard is only as complete as the probes registered.
 */
public interface MoneyRecordProbe {

    /** Human-readable name for the error message, e.g. "payments". */
    String source();

    /** True if the module holds at least one money record (soft-deleted rows included). */
    boolean hasMoneyRecords();
}