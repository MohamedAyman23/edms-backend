package com.almanara.edms.finance.settings.service;

/**
 * Implemented by every module that stores money (orders, invoices, payments, expenses...).
 * FinanceSettingsService refuses to change the base currency while ANY probe reports records,
 * because stored amounts are never converted and would be silently relabelled.
 *
 * Add one implementation per money-holding module. The guard is only as complete as the probes registered.
 */
public interface MoneyRecordProbe {

    /** Human-readable module name for the error message, e.g. "orders". */
    String source();

    /** True if the module holds at least one money record (soft-deleted rows included). */
    boolean hasMoneyRecords();
}