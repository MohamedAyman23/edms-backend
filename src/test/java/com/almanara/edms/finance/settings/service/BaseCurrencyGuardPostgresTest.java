package com.almanara.edms.finance.settings.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.finance.settings.dto.FinanceSettingsRequest;
import com.almanara.edms.finance.settings.mapper.FinanceSettingsMapperImpl;
import com.almanara.edms.support.LoopbackContainers;

/**
 * B7 against a real PostgreSQL: the base currency cannot change while financial documents, payments or expenses
 * (including soft-deleted ones) hold base-currency amounts. Orders carry their own currency and do not block.
 * Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class BaseCurrencyGuardPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, FinanceSettingsService.class, FinanceSettingsMapperImpl.class,
            FinanceMoneyRecordProbes.class })
    static class TestConfig {

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
        }
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms",
                        "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration",
                        "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @BeforeEach
    void resetData() throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
        runner().run(context -> {
            try (Connection c = connection(); Statement st = c.createStatement()) {
                st.execute("DELETE FROM edms.financial_documents");
                st.execute("DELETE FROM edms.payments");
                st.execute("DELETE FROM edms.expenses");
                st.execute("DELETE FROM edms.expense_categories");
                st.execute("DELETE FROM edms.generated_documents");
                st.execute("DELETE FROM edms.orders");
                st.execute("DELETE FROM edms.customers");
                st.execute("UPDATE edms.finance_settings SET base_currency = 'EGP'");
            }
        });
    }

    private static FinanceSettingsRequest request(String baseCurrency) {
        return new FinanceSettingsRequest(baseCurrency, 1, null, 30);
    }

    @Test
    void financialDocumentRejectsTheChange() {
        runner().run(context -> {
            seedFinancialDocument(true);
            FinanceSettingsService service = context.getBean(FinanceSettingsService.class);

            assertThatThrownBy(() -> service.update(request("USD")))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("financial documents");
            assertThat(service.get().baseCurrency()).isEqualTo("EGP");
        });
    }

    @Test
    void softDeletedFinancialDocumentStillRejectsTheChange() {
        runner().run(context -> {
            seedFinancialDocument(false);

            assertThatThrownBy(() -> context.getBean(FinanceSettingsService.class).update(request("USD")))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("financial documents");
        });
    }

    @Test
    void paymentRejectsTheChange() {
        runner().run(context -> {
            exec("INSERT INTO edms.payments (payment_number, amount, currency, payment_date)"
                    + " VALUES ('PAY-1', 10, 'EGP', current_date)");

            assertThatThrownBy(() -> context.getBean(FinanceSettingsService.class).update(request("USD")))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("payments");
        });
    }

    @Test
    void expenseRejectsTheChange() {
        runner().run(context -> {
            UUID categoryId = UUID.randomUUID();
            exec("INSERT INTO edms.expense_categories (id, code, name) VALUES (?, 'CAT-1', 'Freight')", categoryId);
            exec("INSERT INTO edms.expenses (expense_number, category_id, amount, currency, expense_date)"
                    + " VALUES ('EXP-1', ?, 10, 'EGP', current_date)", categoryId);

            assertThatThrownBy(() -> context.getBean(FinanceSettingsService.class).update(request("USD")))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("expenses");
        });
    }

    @Test
    void noFinancialRecordsAllowsTheChange() {
        runner().run(context -> {
            FinanceSettingsService service = context.getBean(FinanceSettingsService.class);

            service.update(request("usd"));

            assertThat(service.get().baseCurrency()).isEqualTo("USD");
        });
    }

    @Test
    void sameCurrencyIsAllowedEvenWithFinancialRecords() {
        runner().run(context -> {
            exec("INSERT INTO edms.payments (payment_number, amount, currency, payment_date)"
                    + " VALUES ('PAY-1', 10, 'EGP', current_date)");
            FinanceSettingsService service = context.getBean(FinanceSettingsService.class);

            assertThatCode(() -> service.update(request("egp"))).doesNotThrowAnyException();
            assertThat(service.get().baseCurrency()).isEqualTo("EGP");
        });
    }

    @Test
    void ordersAloneDoNotBlockTheChange() {
        runner().run(context -> {
            UUID customerId = UUID.randomUUID();
            exec("INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, 'CUST-1', 'Acme')",
                    customerId);
            exec("INSERT INTO edms.orders (id, created_at, updated_at, order_number, customer_id, order_type, status,"
                    + " currency, total_amount) VALUES (?, now(), now(), 'ORD-1', ?, 'PURCHASE', 'DRAFT', 'EUR', 99)",
                    UUID.randomUUID(), customerId);
            FinanceSettingsService service = context.getBean(FinanceSettingsService.class);

            service.update(request("USD"));

            assertThat(service.get().baseCurrency()).isEqualTo("USD");
        });
    }

    // ---------------------------------------------------------------- seeding (plain JDBC)

    private void seedFinancialDocument(boolean active) throws SQLException {
        UUID typeId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        exec("INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'Invoice')", typeId,
                "GUARD-" + typeId.toString().substring(0, 8));
        exec("INSERT INTO edms.generated_documents (id, document_number, document_type_id, status, file_name,"
                + " storage_key) VALUES (?, ?, ?, 'COMPLETED', 'f.pdf', ?)", documentId,
                "DOC-" + documentId.toString().substring(0, 8), typeId, "k/" + documentId);
        exec("INSERT INTO edms.financial_documents (document_id, document_role, amount, currency, document_date,"
                + " base_amount, is_active) VALUES (?, 'RECEIVABLE', 100, 'EGP', current_date, 100, ?)", documentId,
                active);
    }

    private static void exec(String sql, Object... params) throws SQLException {
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            ps.executeUpdate();
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
