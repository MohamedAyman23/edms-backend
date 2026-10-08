package com.almanara.edms.finance.settings.service;

import jakarta.persistence.EntityManager;

/**
 * Probe over a table that stores base-currency amounts (base_amount / fx_rate_to_base). Uses a native EXISTS so it
 * also covers tables that have no entity or repository, and it deliberately has no is_active filter: soft-deleted
 * rows still carry amounts that a base-currency change would relabel.
 *
 * {@code table} comes from code (see {@link FinanceMoneyRecordProbes}), never from user input.
 */
public class TableMoneyRecordProbe implements MoneyRecordProbe {

    private final String source;
    private final String table;
    private final EntityManager entityManager;

    public TableMoneyRecordProbe(String source, String table, EntityManager entityManager) {
        this.source = source;
        this.table = table;
        this.entityManager = entityManager;
    }

    @Override
    public String source() {
        return source;
    }

    @Override
    public boolean hasMoneyRecords() {
        Object exists = entityManager.createNativeQuery("SELECT EXISTS (SELECT 1 FROM edms." + table + ")")
                .getSingleResult();
        return Boolean.TRUE.equals(exists);
    }
}
