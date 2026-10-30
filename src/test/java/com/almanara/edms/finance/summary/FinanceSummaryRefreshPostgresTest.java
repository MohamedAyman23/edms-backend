package com.almanara.edms.finance.summary;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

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
import com.almanara.edms.finance.document.mapper.FinancialDocumentMapperImpl;
import com.almanara.edms.finance.document.service.FinancialDocumentService;
import com.almanara.edms.finance.settings.mapper.FinanceSettingsMapper;
import com.almanara.edms.finance.settings.mapper.FinanceSettingsMapperImpl;
import com.almanara.edms.finance.settings.repository.FinanceSettingsRepository;
import com.almanara.edms.finance.settings.service.FinanceSettingsService;
import com.almanara.edms.finance.summary.dto.FinanceSummaryResponse;
import com.almanara.edms.finance.summary.mapper.FinanceSummaryMapper;
import com.almanara.edms.finance.summary.mapper.FinanceSummaryMapperImpl;
import com.almanara.edms.finance.summary.repository.FinanceSummaryRepository;
import com.almanara.edms.finance.summary.service.FinanceSummaryService;
import com.almanara.edms.finance.settings.service.FinanceMoneyRecordProbes;
import com.almanara.edms.support.LoopbackContainers;

/**
 * B6 against a real PostgreSQL: recording a NEW financial document refreshes finance_summary after commit.
 * Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class FinanceSummaryRefreshPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final Instant UNTOUCHED = Instant.parse("2000-01-01T00:00:00Z");

    /** Lets one test make the (otherwise real) recalculation fail. */
    private static final AtomicBoolean FAIL_RECALCULATION = new AtomicBoolean();

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, FinancialDocumentService.class, FinancialDocumentMapperImpl.class,
            FinanceSettingsService.class, FinanceSettingsMapperImpl.class, FinanceSummaryMapperImpl.class,
            FinanceMoneyRecordProbes.class })
    static class TestConfig {

        @Bean
        AuditLogService auditLogService() {
            return org.mockito.Mockito.mock(AuditLogService.class);
        }

        @Bean
        FinanceSummaryService financeSummaryService(FinanceSummaryRepository repository,
                FinanceSummaryMapper mapper, FinanceSettingsService settings) {
            return new FinanceSummaryService(repository, mapper, settings) {
                @Override
                public FinanceSummaryResponse recalculate() {
                    if (FAIL_RECALCULATION.get()) {
                        throw new IllegalStateException("recalculation failed on purpose");
                    }
                    return super.recalculate();
                }
            };
        }
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?")
                                + "currentSchema=edms", // the summary's native SQL uses unqualified table names, as in production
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
        FAIL_RECALCULATION.set(false);
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
        runner().run(context -> {
            try (Connection c = connection(); Statement st = c.createStatement()) {
                st.execute("DELETE FROM edms.financial_documents");
                st.execute("DELETE FROM edms.document_selections");
                st.execute("DELETE FROM edms.generated_documents");
                st.execute("DELETE FROM edms.orders");
                st.execute("DELETE FROM edms.customers");
                st.execute("UPDATE edms.finance_summary SET outstanding_receivables_base = 0, upcoming_payables_base = 0,"
                        + " cash_in_transit_base = 0, receivables_0_30_base = 0, receivables_31_60_base = 0,"
                        + " receivables_61_90_base = 0, receivables_90_plus_base = 0, last_recalculated_at = TIMESTAMPTZ '2000-01-01 00:00:00+00'");
            }
        });
    }

    @Test
    void newReceivableIsReflectedInTheSummaryAfterCommit() {
        runner().run(context -> {
            Instant before = Instant.now().minusSeconds(5);
            UUID documentId = seedInvoice("COMMERCIAL_INVOICE", new BigDecimal("1500.00"));

            assertThat(context.getBean(FinancialDocumentService.class).recordFromGeneratedDocument(documentId))
                    .isPresent();

            FinanceSummaryResponse summary = context.getBean(FinanceSummaryService.class).get();
            assertThat(summary.outstandingReceivablesBase()).isEqualByComparingTo("1500.00");
            assertThat(summary.receivables0To30Base()).isEqualByComparingTo("1500.00"); // dated today
            assertThat(summary.receivables31To60Base()).isEqualByComparingTo("0");
            assertThat(summary.receivables90PlusBase()).isEqualByComparingTo("0");
            assertThat(summary.lastRecalculatedAt()).isAfter(before);
        });
    }

    @Test
    void recordingTheSameDocumentTwiceDoesNotDoubleCount() {
        runner().run(context -> {
            UUID documentId = seedInvoice("COMMERCIAL_INVOICE", new BigDecimal("1500.00"));
            FinancialDocumentService service = context.getBean(FinancialDocumentService.class);

            service.recordFromGeneratedDocument(documentId);
            service.recordFromGeneratedDocument(documentId);

            assertThat(count("SELECT count(*) FROM edms.financial_documents WHERE document_id = '" + documentId + "'"))
                    .isEqualTo(1);
            assertThat(context.getBean(FinanceSummaryService.class).get().outstandingReceivablesBase())
                    .isEqualByComparingTo("1500.00");
        });
    }

    @Test
    void nonFinancialDocumentTypesDoNotChangeTheSummary() {
        runner().run(context -> {
            UUID documentId = seedInvoice("PACKING_LIST", new BigDecimal("900.00"));

            assertThat(context.getBean(FinancialDocumentService.class).recordFromGeneratedDocument(documentId))
                    .isEmpty();

            FinanceSummaryResponse summary = context.getBean(FinanceSummaryService.class).get();
            assertThat(summary.outstandingReceivablesBase()).isEqualByComparingTo("0");
            assertThat(summary.lastRecalculatedAt()).isEqualTo(UNTOUCHED);
            assertThat(count("SELECT count(*) FROM edms.financial_documents")).isZero();
        });
    }

    @Test
    void aFailingRecalculationDoesNotRollBackTheFinancialDocument() {
        runner().run(context -> {
            UUID documentId = seedInvoice("COMMERCIAL_INVOICE", new BigDecimal("1500.00"));
            FAIL_RECALCULATION.set(true);

            assertThat(context.getBean(FinancialDocumentService.class).recordFromGeneratedDocument(documentId))
                    .isPresent();

            assertThat(count("SELECT count(*) FROM edms.financial_documents WHERE document_id = '" + documentId + "'"))
                    .isEqualTo(1);
            FinanceSummaryResponse summary = context.getBean(FinanceSummaryService.class).get();
            assertThat(summary.outstandingReceivablesBase()).isEqualByComparingTo("0"); // stale, but nothing lost
            assertThat(summary.lastRecalculatedAt()).isEqualTo(UNTOUCHED);
        });
    }

    /** NEW-1: a soft-deleted selection is no longer part of the document: it is not read for the amount. */
    @Test
    void aSoftDeletedOrdersSelectionIsNotRecorded() {
        runner().run(context -> {
            UUID documentId = seedInvoice("COMMERCIAL_INVOICE", new BigDecimal("1500.00"));
            try (Connection c = connection()) {
                exec(c, "UPDATE edms.document_selections SET is_active = FALSE WHERE generated_document_id = ?",
                        documentId);
            }

            assertThat(context.getBean(FinancialDocumentService.class).recordFromGeneratedDocument(documentId))
                    .isEmpty();

            assertThat(count("SELECT count(*) FROM edms.financial_documents WHERE document_id = '" + documentId + "'"))
                    .isZero();
        });
    }

    // ---------------------------------------------------------------- seeding (plain JDBC)

    /** Order in the base currency + generated document of {@code typeCode} + its "orders" selection. */
    private UUID seedInvoice(String typeCode, BigDecimal orderTotal) throws SQLException {
        try (Connection c = connection()) {
            String baseCurrency = scalar(c, "SELECT base_currency FROM edms.finance_settings WHERE is_active = TRUE LIMIT 1");
            UUID customerId = UUID.randomUUID();
            UUID orderId = UUID.randomUUID();
            UUID documentId = UUID.randomUUID();

            exec(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'Acme Ltd')",
                    customerId, "CUST-" + customerId.toString().substring(0, 8));
            exec(c, "INSERT INTO edms.orders (id, created_at, updated_at, order_number, customer_id, order_type, status,"
                    + " currency, total_amount) VALUES (?, now(), now(), ?, ?, 'PURCHASE', 'DRAFT', ?, ?)",
                    orderId, "ORD-" + orderId.toString().substring(0, 8), customerId, baseCurrency, orderTotal);
            exec(c, "INSERT INTO edms.document_types (code, name) VALUES (?, ?) ON CONFLICT (code) DO NOTHING",
                    typeCode, typeCode);
            exec(c, "INSERT INTO edms.generated_documents (id, document_number, document_type_id, status, file_name,"
                    + " storage_key) VALUES (?, ?, (SELECT id FROM edms.document_types WHERE code = ?), 'COMPLETED',"
                    + " 'f.pdf', ?)",
                    documentId, "DOC-" + documentId.toString().substring(0, 8), typeCode, "k/" + documentId);
            exec(c, "INSERT INTO edms.document_selections (generated_document_id, table_name, row_ids, field_names)"
                    + " VALUES (?, 'orders', ?::jsonb, '[]'::jsonb)", documentId, "[\"" + orderId + "\"]");
            return documentId;
        }
    }

    private static void exec(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            ps.executeUpdate();
        }
    }

    private static String scalar(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static long count(String sql) throws SQLException {
        try (Connection c = connection()) {
            return Long.parseLong(scalar(c, sql));
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
