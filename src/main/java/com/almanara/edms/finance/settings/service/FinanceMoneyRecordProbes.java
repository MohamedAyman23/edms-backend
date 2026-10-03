package com.almanara.edms.finance.settings.service;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * The tables that hold base-currency amounts. FinanceSettingsService refuses a base-currency change while any of
 * them has rows (see {@link MoneyRecordProbe}). Add a probe here when another table starts storing base_amount.
 */
@Configuration
public class FinanceMoneyRecordProbes {

    @PersistenceContext
    private EntityManager entityManager;

    @Bean
    MoneyRecordProbe financialDocumentsMoneyRecordProbe() {
        return new TableMoneyRecordProbe("financial documents", "financial_documents", entityManager);
    }

    @Bean
    MoneyRecordProbe paymentsMoneyRecordProbe() {
        return new TableMoneyRecordProbe("payments", "payments", entityManager);
    }

    @Bean
    MoneyRecordProbe expensesMoneyRecordProbe() {
        return new TableMoneyRecordProbe("expenses", "expenses", entityManager);
    }
}
