package com.almanara.edms.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.Configurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.NewItem;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.NewRequest;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.service.BulkItemProtocol;
import com.almanara.edms.document.engine.service.BulkItemProtocol.ItemResult;
import com.almanara.edms.document.engine.service.BulkItemProtocol.Status;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.engine.service.ItemDecision;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.CreateCommand;
import com.almanara.edms.document.generated.GeneratedDocumentMapperImpl;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.numbering.NumberingConfigurationMapperImpl;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionMapperImpl;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.file.service.FileStorageService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 T030.6 application-path evidence: {@link BulkItemProtocol} with the application's own beans on the real
 * Flyway schema (V1-V33) of a disposable PostgreSQL 16 container: the auto-configured {@code JpaTransactionManager},
 * Hikari data source and {@code JdbcClient}, the real {@link BulkGenerationLedger}, {@link BulkTransactionRunner},
 * {@link ShipmentBulkItemExecutor} and the shared services under it. Only file storage, the data fetcher, the data
 * access guard, signatures, the engine and RabbitMQ are mocked (as in {@code BulkManualLockOrderPostgresTest}).
 * <p>
 * It does not prove lock order (the gate is not observed against numbering or shipment here) and says nothing about a
 * production database's default isolation. A skipped class proves nothing.
 */
@Testcontainers(disabledWithoutDocker = true)
class BulkItemProtocolApplicationPathPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final List<TableData> TABLES = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));
    private static final Duration GATE_WAIT = Duration.ofSeconds(5);
    private static AnnotationConfigApplicationContext ctx;

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, GeneratedDocumentService.class,
            GeneratedDocumentMapperImpl.class, NumberingService.class, NumberingConfigurationMapperImpl.class,
            DocumentDataResolver.class, DocumentSelectionService.class, DocumentSelectionMapperImpl.class,
            ShipmentBulkItemExecutor.class, BulkTransactionRunner.class, BulkGenerationLedger.class,
            BulkItemProtocol.class, OutboxMessagePublisher.class, AuditLogService.class,
            com.almanara.edms.shipment.service.ShipmentCustomValuesService.class })
    static class TestConfig {

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder().build();
        }

        @Bean
        RabbitTemplate rabbitTemplate() {
            return mock(RabbitTemplate.class);
        }

        @Bean
        FileStorageService fileStorageService() {
            return mock(FileStorageService.class);
        }

        @Bean
        DataFetcherService dataFetcherService() {
            DataFetcherService fetcher = mock(DataFetcherService.class);
            org.mockito.Mockito.when(fetcher.isTableRegistered("shipments")).thenReturn(true);
            return fetcher;
        }

        @Bean
        DocumentDataAccess documentDataAccess() {
            return mock(DocumentDataAccess.class);
        }

        @Bean
        SignatureService signatureService() {
            return mock(SignatureService.class);
        }

        @Bean
        DocumentEngineService documentEngineService() {
            return mock(DocumentEngineService.class);
        }

        @Bean
        DocumentCodeGenerator documentCodeGenerator() {
            return mock(DocumentCodeGenerator.class);
        }
    }

    @BeforeAll
    static void start() throws SQLException {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        ctx = new AnnotationConfigApplicationContext();
        TestPropertyValues.of("spring.datasource.url=" + url, "spring.datasource.username=" + POSTGRES.getUsername(),
                "spring.datasource.password=" + POSTGRES.getPassword(), "spring.flyway.schemas=edms",
                "spring.flyway.create-schemas=true", "spring.flyway.locations=classpath:db/migration",
                "spring.jpa.hibernate.ddl-auto=none", "spring.jpa.properties.hibernate.default_schema=edms",
                "app.outbox.confirm-timeout-ms=50").applyTo(ctx);
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                JdbcTemplateAutoConfiguration.class, JdbcClientAutoConfiguration.class, TransactionAutoConfiguration.class,
                FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
        try (Connection c = raw(); Statement s = c.createStatement()) {
            // test-owned, in the disposable container only: a commit-time (deferred) failure that Hibernate cannot see
            s.execute("CREATE TABLE edms.x_parent (id uuid PRIMARY KEY)");
            s.execute("CREATE TABLE edms.x_child (id uuid PRIMARY KEY, parent_id uuid, CONSTRAINT x_child_parent "
                    + "FOREIGN KEY (parent_id) REFERENCES edms.x_parent (id) DEFERRABLE INITIALLY DEFERRED)");
        }
    }

    @AfterAll
    static void stop() {
        ctx.close();
    }

    @BeforeEach
    void authenticate() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("tester", null, List.of()));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ 1. beans on the application path

    @Test
    void theRunnerUsesTheJpaTransactionManagerOverTheHikariDataSourceAndTheLedgerUsesTheAutoConfiguredJdbcClient() {
        PlatformTransactionManager manager = ctx.getBean(PlatformTransactionManager.class);
        assertThat(manager).isInstanceOf(JpaTransactionManager.class);
        assertThat(((JpaTransactionManager) manager).getDataSource()).isSameAs(ctx.getBean(DataSource.class));
        assertThat(ctx.getBean(DataSource.class).getClass().getName()).contains("Hikari");
        assertThat(ReflectionTestUtils.getField(ctx.getBean(BulkTransactionRunner.class), "transactionManager"))
                .isSameAs(manager);
        assertThat(ReflectionTestUtils.getField(ctx.getBean(BulkGenerationLedger.class), "jdbc"))
                .as("the ledger's JdbcClient is the auto-configured bean, not a hand-built one")
                .isSameAs(ctx.getBean(JdbcClient.class));
        ev("1 transactionManager=" + manager.getClass().getName() + " dataSource="
                + ctx.getBean(DataSource.class).getClass().getName());
    }

    // ------------------------------------------------------------------ 2 + 6. one backend, one transaction, isolation

    @Test
    void insideTheProtocolTransactionTheEntityManagerAndTheLedgerJdbcClientShareOneBackendAndOneTransaction() {
        Seeded s = seedRequest();
        AtomicReference<String> jpa = new AtomicReference<>();
        AtomicReference<String> jdbc = new AtomicReference<>();
        AtomicReference<String> jpaIsolation = new AtomicReference<>();
        AtomicReference<String> jdbcIsolation = new AtomicReference<>();

        ItemResult result = protocol().run(s.requestId, s.itemId, GATE_WAIT, () -> {
            String identity = "select pg_backend_pid() || ':' || txid_current()";
            jpa.set(String.valueOf(entityManager().createNativeQuery(identity).getSingleResult()));
            jdbc.set(ledgerJdbc().sql(identity).query(String.class).single());
            jpaIsolation.set(String.valueOf(entityManager().createNativeQuery("SHOW transaction_isolation")
                    .getSingleResult()));
            jdbcIsolation.set(ledgerJdbc().sql("SHOW transaction_isolation").query(String.class).single());
            return new ItemDecision(ItemDecision.Outcome.REJECTED, "NO_TEMPLATE", null, false, false);
        });

        assertThat(result.status()).isEqualTo(Status.RECORDED);
        assertThat(jpa.get()).isEqualTo(jdbc.get());
        assertThat(jpaIsolation.get()).isEqualTo(jdbcIsolation.get());
        ev("2 backend:txid seen by EntityManager and ledger JdbcClient = " + jpa.get() + " / " + jdbc.get());
        ev("6 observed transaction_isolation inside the runner transaction = " + jpaIsolation.get()
                + " (disposable container default; no isolation is configured by the application)");
    }

    // ------------------------------------------------------------------ 3. confirmed rollback leaves nothing

    @Test
    void aConfirmedRollbackLeavesNoDocumentOutboxCounterOutcomeOrEvent() throws SQLException {
        Seeded s = seedRequest();
        AtomicReference<Integer> docsInside = new AtomicReference<>();

        ItemResult result = protocol().run(s.requestId, s.itemId, GATE_WAIT, () -> {
            ItemDecision created = executor().decideCreate(command(s.fx));
            assertThat(created.outcome()).isEqualTo(ItemDecision.Outcome.QUEUED);
            docsInside.set(Integer.valueOf(ledgerJdbc().sql(
                    "SELECT count(*) FROM edms.generated_documents WHERE document_type_id = :t")
                    .param("t", s.fx.type).query(Integer.class).single()));
            // as when the locked re-check finds a document after create: effects written, must not commit
            return new ItemDecision(ItemDecision.Outcome.ALREADY_EXISTS, null, created.document(), false, true);
        });

        assertThat(docsInside.get()).as("the effects really existed inside the transaction").isEqualTo(1);
        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(result.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(result.rollbackConfirmed()).isTrue();
        assertNothingCommitted(s);
    }

    // ------------------------------------------------------------------ 4. commit persists everything together

    @Test
    void aSuccessfulCommitPersistsDocumentOutboxCounterOutcomeAndEventTogether() throws SQLException {
        Seeded s = seedRequest();

        ItemResult result = protocol().run(s.requestId, s.itemId, GATE_WAIT,
                () -> executor().decideCreate(command(s.fx)));

        assertThat(result.status()).isEqualTo(Status.RECORDED);
        assertThat(result.classification()).isEqualTo(Classification.COMMITTED);
        assertThat(count("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + s.fx.type + "'"))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM edms.outbox_messages o JOIN edms.generated_documents d "
                + "ON d.id = o.aggregate_id WHERE d.document_type_id = '" + s.fx.type + "'")).isEqualTo(1);
        assertThat(count("SELECT current_sequence FROM edms.numbering_configurations WHERE id = '" + s.fx.numbering
                + "'")).isEqualTo(1);
        var item = ctx.getBean(BulkGenerationLedger.class).findItems(s.requestId).get(0);
        assertThat(item.state()).isEqualTo("QUEUED");
        assertThat(item.documentId()).isEqualTo(result.decision().document().getId());
        assertThat(ctx.getBean(BulkGenerationLedger.class).findEvents(s.requestId).stream()
                .filter(e -> "ITEM_OUTCOME".equals(e.kind()) && "QUEUED".equals(e.toState())).count()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 5. commit failure on the real manager

    @Test
    void aCommitTimeFailureOnTheJpaManagerIsUncertainNeverAConfirmedRollbackAndNothingSurvives() throws SQLException {
        Seeded s = seedRequest();

        ItemResult result = protocol().run(s.requestId, s.itemId, GATE_WAIT, () -> {
            ItemDecision created = executor().decideCreate(command(s.fx));
            // PostgreSQL reports a deferred foreign key violation only at COMMIT
            ledgerJdbc().sql("INSERT INTO edms.x_child (id, parent_id) VALUES (:id, :parent)")
                    .param("id", UUID.randomUUID()).param("parent", UUID.randomUUID()).update();
            return created;
        });

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(result.classification()).isEqualTo(Classification.UNCERTAIN);
        assertThat(result.rollbackConfirmed()).isFalse();
        assertThat(result.itemState()).isNull();
        assertThat(count("SELECT count(*) FROM edms.x_child")).isZero();
        assertNothingCommitted(s);
    }

    // ------------------------------------------------------------------ ORC-1: real executor, ledger-only Case 1

    @Test
    void orc1_anUnpublishedTemplateFoundByTheRealRevalidationCommitsALedgerOnlyNoTemplateOutcome()
            throws SQLException {
        Seeded s = seedRequest(false, true);
        long documentsBefore = documentsOf(s);
        long outboxBefore = outboxTotal();
        long sequenceBefore = sequenceOf(s);

        ItemResult result = protocol().run(s.requestId, s.itemId, GATE_WAIT,
                () -> executor().decideCreate(command(s.fx)));

        assertLedgerOnlyRejection(s, result, "NO_TEMPLATE");
        assertThat(documentsOf(s) - documentsBefore).as("generated documents delta").isZero();
        assertThat(outboxTotal() - outboxBefore).as("outbox rows delta").isZero();
        assertThat(sequenceOf(s) - sequenceBefore).as("numbering sequence delta").isZero();
    }

    @Test
    void orc1_aMissingNumberingConfigurationFoundByTheRealRevalidationCommitsALedgerOnlyNumberingInactiveOutcome()
            throws SQLException {
        Seeded s = seedRequest(true, false);
        long documentsBefore = documentsOf(s);
        long outboxBefore = outboxTotal();

        ItemResult result = protocol().run(s.requestId, s.itemId, GATE_WAIT,
                () -> executor().decideCreate(command(s.fx)));

        assertLedgerOnlyRejection(s, result, "NUMBERING_INACTIVE");
        assertThat(documentsOf(s) - documentsBefore).as("generated documents delta").isZero();
        assertThat(outboxTotal() - outboxBefore).as("outbox rows delta").isZero();
    }

    private static void assertLedgerOnlyRejection(Seeded s, ItemResult result, String reason) {
        assertThat(result.status()).isEqualTo(Status.RECORDED);
        assertThat(result.classification()).isEqualTo(Classification.COMMITTED);
        assertThat(result.ledgerOnly()).isTrue();
        assertThat(result.decision().outcome()).isEqualTo(ItemDecision.Outcome.REJECTED);
        assertThat(result.decision().reason()).isEqualTo(reason);
        BulkGenerationLedger ledger = ctx.getBean(BulkGenerationLedger.class);
        var item = ledger.findItems(s.requestId).get(0);
        assertThat(item.state()).isEqualTo("REJECTED");
        assertThat(item.reasonCode()).isEqualTo(reason);
        assertThat(item.documentId()).isNull();
        assertThat(item.resolvedAt()).isNotNull();
        assertThat(ledger.findEvents(s.requestId).stream().filter(e -> "ITEM_OUTCOME".equals(e.kind()))
                .map(e -> e.toState()).toList()).containsExactly("REJECTED");
        assertThat(ledger.findRequest(s.requestId).orElseThrow().status()).isEqualTo("OPEN");
    }

    // ------------------------------------------------------------------ helpers

    private record Seeded(Fx fx, UUID requestId, UUID itemId) {
    }

    private record Fx(UUID shipment, UUID type, UUID numbering) {
    }

    private static void assertNothingCommitted(Seeded s) throws SQLException {
        assertThat(count("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + s.fx.type + "'"))
                .isZero();
        assertThat(count("SELECT count(*) FROM edms.outbox_messages WHERE type = 'DOCUMENT_GENERATION' AND NOT EXISTS "
                + "(SELECT 1 FROM edms.generated_documents d WHERE d.id = aggregate_id)")).isZero();
        assertThat(count("SELECT current_sequence FROM edms.numbering_configurations WHERE id = '" + s.fx.numbering
                + "'")).as("the number was rolled back with the transaction").isZero();
        BulkGenerationLedger ledger = ctx.getBean(BulkGenerationLedger.class);
        assertThat(ledger.findItemState(s.itemId)).contains("PENDING");
        assertThat(ledger.findEvents(s.requestId).stream().filter(e -> "ITEM_OUTCOME".equals(e.kind())).count())
                .isZero();
    }

    private static BulkItemProtocol protocol() {
        return ctx.getBean(BulkItemProtocol.class);
    }

    private static ShipmentBulkItemExecutor executor() {
        return ctx.getBean(ShipmentBulkItemExecutor.class);
    }

    private static JdbcClient ledgerJdbc() {
        return (JdbcClient) ReflectionTestUtils.getField(ctx.getBean(BulkGenerationLedger.class), "jdbc");
    }

    private static EntityManager entityManager() {
        return SharedEntityManagerCreator.createSharedEntityManager(ctx.getBean(EntityManagerFactory.class));
    }

    private static CreateCommand command(Fx fx) {
        return new CreateCommand(fx.shipment, fx.type, "EXCEL", false, null, "tester", Map.of(), List.of(), TABLES);
    }

    private static Seeded seedRequest() {
        return seedRequest(true, true);
    }

    private static Seeded seedRequest(boolean publishedTemplate, boolean numberingConfiguration) {
        try {
            Fx fx = seedBusiness(publishedTemplate, numberingConfiguration);
            UUID requestId = UUID.randomUUID();
            UUID itemId = UUID.randomUUID();
            BulkGenerationLedger ledger = ctx.getBean(BulkGenerationLedger.class);
            var outcome = ctx.getBean(BulkTransactionRunner.class).run(() -> {
                ledger.insertRequest(new NewRequest(requestId, fx.shipment, "SHP-AP", UUID.randomUUID(), "Tester"));
                ledger.insertItem(new NewItem(itemId, requestId, 1, fx.type, "T", "Type", "EXPLICIT", "CREATE", null));
                ledger.insertRequestAcceptedEvent(requestId);
                return null;
            });
            assertThat(outcome.classification()).isEqualTo(Classification.COMMITTED);
            return new Seeded(fx, requestId, itemId);
        } catch (SQLException e) {
            throw new AssertionError("HARNESS: seeding failed", e);
        }
    }

    private static Fx seedBusiness(boolean publishedTemplate, boolean numberingConfiguration) throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        UUID type = UUID.randomUUID();
        UUID numbering = UUID.randomUUID();
        UUID template = UUID.randomUUID();
        String code = "T" + type.toString().substring(0, 6).toUpperCase();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'AP')", customer,
                    "C" + customer.toString().substring(0, 8));
            update(c, "INSERT INTO edms.shipments (id, shipment_number, customer_id) VALUES (?, ?, ?)", shipment,
                    "S" + shipment.toString().substring(0, 8), customer);
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'AP')", type, code);
            if (numberingConfiguration) {
                update(c, """
                        INSERT INTO edms.numbering_configurations
                            (id, document_type_id, prefix, sequence_start, current_sequence, padding, reset_policy)
                        VALUES (?, ?, ?, 1, 0, 6, 'NEVER')""", numbering, type, code);
            }
            update(c, "INSERT INTO edms.templates (id, document_type_id, name, format) VALUES (?, ?, 'T', 'EXCEL')",
                    template, type);
            if (publishedTemplate) {
                update(c, """
                        INSERT INTO edms.template_versions (id, template_id, version_number, status, source_type)
                        VALUES (?, ?, 1, 'PUBLISHED', 'UPLOADED_EXCEL')""", UUID.randomUUID(), template);
            }
        }
        return new Fx(shipment, type, numbering);
    }

    private static long documentsOf(Seeded s) throws SQLException {
        return count("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + s.fx.type + "'");
    }

    private static long outboxTotal() throws SQLException {
        return count("SELECT count(*) FROM edms.outbox_messages WHERE type = 'DOCUMENT_GENERATION'");
    }

    private static long sequenceOf(Seeded s) throws SQLException {
        return count("SELECT current_sequence FROM edms.numbering_configurations WHERE id = '" + s.fx.numbering + "'");
    }

    private static long count(String sql) throws SQLException {
        try (Connection c = raw(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            ps.executeUpdate();
        }
    }

    private static Connection raw() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void ev(String s) {
        System.out.println("[T030.6-APP-PATH-EVIDENCE] " + s);
    }
}
