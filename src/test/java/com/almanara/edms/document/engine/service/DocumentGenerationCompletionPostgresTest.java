package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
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
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.document.engine.exception.GenerationSupersededException;
import com.almanara.edms.document.generated.GeneratedDocumentMapperImpl;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.finance.document.mapper.FinancialDocumentMapperImpl;
import com.almanara.edms.finance.document.service.FinancialDocumentService;
import com.almanara.edms.finance.settings.mapper.FinanceSettingsMapperImpl;
import com.almanara.edms.finance.settings.service.FinanceMoneyRecordProbes;
import com.almanara.edms.finance.settings.service.FinanceSettingsService;
import com.almanara.edms.finance.summary.mapper.FinanceSummaryMapperImpl;
import com.almanara.edms.finance.summary.service.FinanceSummaryService;
import com.almanara.edms.support.LoopbackContainers;

/**
 * DOC-G1 against a real PostgreSQL: an invoice cancelled or deleted while it was generating is never COMPLETED and
 * never gets a financial_documents row, including when the cancel commits while the file is being persisted.
 * Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class DocumentGenerationCompletionPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final String OLD_KEY = "documents/pending/old.pdf";

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, DocumentGenerationTransactionService.class, DocumentDataResolver.class, GeneratedDocumentMapperImpl.class,
            FinancialDocumentService.class, FinancialDocumentMapperImpl.class, FinanceSettingsService.class,
            FinanceSettingsMapperImpl.class, FinanceSummaryService.class, FinanceSummaryMapperImpl.class,
            FinanceMoneyRecordProbes.class })
    static class TestConfig {

        @Bean
        AuditLogService auditLogService() {
            return org.mockito.Mockito.mock(AuditLogService.class);
        }

        @Bean
        DataFetcherService dataFetcherService() {
            return org.mockito.Mockito.mock(DataFetcherService.class); // not used when persisting a file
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
                                + "currentSchema=edms",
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
                st.execute("DELETE FROM edms.document_selections");
                st.execute("DELETE FROM edms.generated_documents");
                st.execute("DELETE FROM edms.orders");
                st.execute("DELETE FROM edms.customers");
            }
        });
    }

    @Test
    void aProcessingInvoiceIsCompletedAndRecorded() {
        runner().run(context -> {
            UUID documentId = seedProcessingInvoice();

            context.getBean(DocumentGenerationTransactionService.class).persistGeneratedFile(documentId, 0, upload(),
                    "application/pdf");

            assertThat(column(documentId, "status")).isEqualTo("COMPLETED");
            assertThat(column(documentId, "storage_key")).isEqualTo("generated/pdf/Invoice_N.pdf");
            assertThat(financialRows(documentId)).isEqualTo(1);
        });
    }

    @Test
    void anInvoiceCancelledWhileGeneratingStaysCancelledWithoutAFinancialRecord() {
        runner().run(context -> {
            UUID documentId = seedProcessingInvoice();
            update("UPDATE edms.generated_documents SET status = 'CANCELLED', version = version + 1 WHERE id = ?",
                    documentId);

            assertThatThrownBy(() -> context.getBean(DocumentGenerationTransactionService.class)
                    .persistGeneratedFile(documentId, 0, upload(), "application/pdf"))
                    .isInstanceOf(GenerationSupersededException.class);

            assertThat(column(documentId, "status")).isEqualTo("CANCELLED");
            assertThat(column(documentId, "storage_key")).isEqualTo(OLD_KEY);
            assertThat(column(documentId, "document_version")).isEqualTo("V1.0");
            assertThat(financialRows(documentId)).isZero();
        });
    }

    @Test
    void anInvoiceDeletedWhileGeneratingIsNotCompletedOrRecorded() {
        runner().run(context -> {
            UUID documentId = seedProcessingInvoice();
            update("UPDATE edms.generated_documents SET is_active = FALSE, version = version + 1 WHERE id = ?",
                    documentId);

            assertThatThrownBy(() -> context.getBean(DocumentGenerationTransactionService.class)
                    .persistGeneratedFile(documentId, 0, upload(), "application/pdf"))
                    .isInstanceOf(GenerationSupersededException.class);

            assertThat(column(documentId, "status")).isEqualTo("PROCESSING");
            assertThat(column(documentId, "storage_key")).isEqualTo(OLD_KEY);
            assertThat(financialRows(documentId)).isZero();
            assertThat(context.getBean(DocumentGenerationTransactionService.class).currentDocument(documentId))
                    .isEqualTo(new DocumentGenerationTransactionService.CurrentDocument(false, OLD_KEY));
        });
    }

    // DE-07: the document was requeued (attempt 2) while attempt 1 rendered: attempt 1's file completes nothing
    @Test
    void aFileOfAnEarlierAttemptLeavesTheRequeuedInvoiceProcessingWithoutAFinancialRecord() {
        runner().run(context -> {
            UUID documentId = seedProcessingInvoice();
            update("UPDATE edms.generated_documents SET generation_attempts = 2, version = version + 1 WHERE id = ?",
                    documentId);

            assertThatThrownBy(() -> context.getBean(DocumentGenerationTransactionService.class)
                    .persistGeneratedFile(documentId, 1, upload(), "application/pdf"))
                    .isInstanceOf(GenerationSupersededException.class);

            assertThat(column(documentId, "status")).isEqualTo("PROCESSING");
            assertThat(column(documentId, "storage_key")).isEqualTo(OLD_KEY);
            assertThat(column(documentId, "document_version")).isEqualTo("V1.0");
            assertThat(financialRows(documentId)).isZero();

            context.getBean(DocumentGenerationTransactionService.class).persistGeneratedFile(documentId, 2, upload(),
                    "application/pdf");
            assertThat(column(documentId, "status")).isEqualTo("COMPLETED");
            assertThat(financialRows(documentId)).isEqualTo(1);
        });
    }

    /**
     * The cancel commits after the persist read the document as PROCESSING (the read is held in an enclosing
     * transaction) and before it writes: the write loses on the optimistic lock before the financial record (its own
     * transaction) is created.
     */
    @Test
    void aCancelCommittedWhileTheFileIsPersistedWinsAndLeavesNoFinancialRecord() {
        runner().run(context -> {
            UUID documentId = seedProcessingInvoice();
            DocumentGenerationTransactionService service = context.getBean(DocumentGenerationTransactionService.class);
            TransactionTemplate transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                // the persist below reads this same (still PROCESSING) instance
                context.getBean(GeneratedDocumentRepository.class).findById(documentId).orElseThrow();
                update("UPDATE edms.generated_documents SET status = 'CANCELLED', version = version + 1 WHERE id = ?",
                        documentId);
                service.persistGeneratedFile(documentId, 0, upload(), "application/pdf");
            })).isInstanceOf(OptimisticLockingFailureException.class);

            assertThat(column(documentId, "status")).isEqualTo("CANCELLED");
            assertThat(financialRows(documentId)).isZero();
            // what the engine re-reads to discard its upload: no longer generating, still on its own file
            assertThat(service.currentDocument(documentId))
                    .isEqualTo(new DocumentGenerationTransactionService.CurrentDocument(false, OLD_KEY));
        });
    }

    // ---------------------------------------------------------------- seeding (plain JDBC)

    private static FileUploadResponse upload() {
        return new FileUploadResponse("Invoice_N.pdf", "generated/pdf/Invoice_N.pdf", null, "x", 7L, "ok");
    }

    /** A PROCESSING COMMERCIAL_INVOICE over one order in the base currency (a financial document type). */
    private static UUID seedProcessingInvoice() throws SQLException {
        try (Connection c = connection()) {
            String baseCurrency = scalar(c, "SELECT base_currency FROM edms.finance_settings WHERE is_active = TRUE LIMIT 1");
            UUID customerId = UUID.randomUUID();
            UUID orderId = UUID.randomUUID();
            UUID documentId = UUID.randomUUID();

            exec(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'Acme Ltd')",
                    customerId, "CUST-" + customerId.toString().substring(0, 8));
            exec(c, "INSERT INTO edms.orders (id, created_at, updated_at, order_number, customer_id, order_type, status,"
                    + " currency, total_amount) VALUES (?, now(), now(), ?, ?, 'PURCHASE', 'DRAFT', ?, ?)",
                    orderId, "ORD-" + orderId.toString().substring(0, 8), customerId, baseCurrency,
                    new BigDecimal("1500.00"));
            exec(c, "INSERT INTO edms.document_types (code, name) VALUES ('COMMERCIAL_INVOICE', 'Commercial Invoice')"
                    + " ON CONFLICT (code) DO NOTHING");
            exec(c, "INSERT INTO edms.generated_documents (id, document_number, document_type_id, status, file_name,"
                    + " storage_key) VALUES (?, ?, (SELECT id FROM edms.document_types WHERE code = 'COMMERCIAL_INVOICE'),"
                    + " 'PROCESSING', 'old.pdf', ?)",
                    documentId, "DOC-" + documentId.toString().substring(0, 8), OLD_KEY);
            exec(c, "INSERT INTO edms.document_selections (generated_document_id, table_name, row_ids, field_names)"
                    + " VALUES (?, 'orders', ?::jsonb, '[]'::jsonb)", documentId, "[\"" + orderId + "\"]");
            return documentId;
        }
    }

    /** Commits a change on its own connection, as a concurrent request would. */
    private static void update(String sql, UUID documentId) {
        try (Connection c = connection()) {
            exec(c, sql, documentId);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String column(UUID documentId, String column) throws SQLException {
        try (Connection c = connection()) {
            return scalar(c, "SELECT " + column + " FROM edms.generated_documents WHERE id = '" + documentId + "'");
        }
    }

    private static long financialRows(UUID documentId) throws SQLException {
        try (Connection c = connection()) {
            return Long.parseLong(scalar(c, "SELECT count(*) FROM edms.financial_documents WHERE document_id = '"
                    + documentId + "'"));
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

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
