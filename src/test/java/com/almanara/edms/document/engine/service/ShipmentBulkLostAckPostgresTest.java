package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.generated.GeneratedDocumentMapperImpl;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.numbering.NumberingConfigurationMapperImpl;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionMapperImpl;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.dto.ShipmentBulkRetryFailedRequest;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;
import com.almanara.edms.support.V1ChainPostgres;

import jakarta.persistence.EntityManagerFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 S-02b (AUD-13): "the commit succeeded, the acknowledgement was lost" on a real PostgreSQL. The transaction
 * manager is a {@link JpaTransactionManager} that, when armed, performs the real commit of the bulk item's transaction
 * and then throws, so the runner classifies the item {@code UNCERTAIN} although the database holds the committed state.
 * The item must then be reported from the re-read state (spec 011 uncertain-commit rule), never as {@code QUEUED} or
 * {@code REQUEUED}, and a resubmission must neither duplicate nor requeue again. A second mode rolls the transaction
 * back and then throws, which the code cannot tell apart: it reports {@code COMMIT_OUTCOME_UNCERTAIN}.
 *
 * <p>
 * Same harness as {@code ShipmentBulkGenerationPostgresTest}: the container and properties come from
 * {@link V1ChainPostgres} (Flyway target 32, checked once after the context refreshes); file storage, the data fetcher,
 * the data-access guard, signatures, the engine and RabbitMQ are mocked; the orchestrator, executor, numbering,
 * document service, outbox publisher, runner and repositories are real.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentBulkLostAckPostgresTest {

    private static final String USER = "tester";
    private static final List<TableData> TABLES = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    private static AnnotationConfigApplicationContext ctx;

    /** What an armed transaction manager does at the commit of the next bulk item's transaction. */
    enum LostAck {
        NONE, COMMIT_THEN_FAIL, ROLLBACK_THEN_FAIL
    }

    /**
     * Fires once, at the commit of the next outermost, writable {@code REQUIRES_NEW} transaction: exactly what
     * {@code BulkTransactionRunner} opens. The orchestrator's reads (read-only or non-transactional) and the joined
     * collaborators inside the item never match it. Only the thread that armed it matches: the outbox fast path
     * commits its own {@code REQUIRES_NEW} transactions on its own threads (AUD-27), and one left over from a fixture
     * must not take the trap. The exception is a {@link TransactionSystemException}, a transaction exception whose
     * commit outcome Spring reports as unknown.
     */
    static final class LostAckTransactionManager extends JpaTransactionManager {

        private final ThreadLocal<Deque<Boolean>> begun = ThreadLocal.withInitial(ArrayDeque::new);
        private volatile LostAck armed = LostAck.NONE;
        private volatile Thread armedBy;

        LostAckTransactionManager(EntityManagerFactory emf) {
            super(emf);
        }

        void arm(LostAck mode) {
            armedBy = Thread.currentThread();
            armed = mode;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            super.doBegin(transaction, definition);
            Deque<Boolean> stack = begun.get();
            stack.push(stack.isEmpty() && !definition.isReadOnly()
                    && definition.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            LostAck mode = armed;
            if (mode != LostAck.NONE && Thread.currentThread() == armedBy && Boolean.TRUE.equals(begun.get().peek())) {
                armed = LostAck.NONE;
                if (mode == LostAck.COMMIT_THEN_FAIL) {
                    super.doCommit(status);
                } else {
                    super.doRollback(status);
                }
                throw new TransactionSystemException("ack lost");
            }
            super.doCommit(status);
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            super.doCleanupAfterCompletion(transaction);
            Deque<Boolean> stack = begun.get();
            if (!stack.isEmpty()) {
                stack.pop();
            }
        }
    }

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, GeneratedDocumentService.class,
            GeneratedDocumentMapperImpl.class, NumberingService.class, NumberingConfigurationMapperImpl.class,
            DocumentSelectionService.class, DocumentSelectionMapperImpl.class, DocumentTypeReadiness.class,
            ShipmentBulkItemExecutor.class, BulkTransactionRunner.class, OutboxMessagePublisher.class,
            AuditLogService.class, ShipmentCustomValuesService.class, ShipmentBulkGenerationService.class })
    static class TestConfig {

        /** Replaces Boot's transaction manager (which backs off when one exists); the repositories use this name. */
        @Bean
        @Primary
        LostAckTransactionManager transactionManager(EntityManagerFactory entityManagerFactory) {
            return new LostAckTransactionManager(entityManagerFactory);
        }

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
            when(fetcher.isTableRegistered("shipments")).thenReturn(true);
            return fetcher;
        }

        /** The real resolver, except that the shipment tables of a batch are fixed. */
        @Bean
        DocumentDataResolver documentDataResolver(DocumentSelectionRepository selectionRepository,
                ShipmentRepository shipmentRepository, DataFetcherService dataFetcherService,
                com.almanara.edms.company.CompanyRepository companyRepository) {
            DocumentDataResolver resolver = spy(
                    new DocumentDataResolver(selectionRepository, shipmentRepository, dataFetcherService, companyRepository));
            doReturn(TABLES).when(resolver).resolveShipmentTables(any());
            return resolver;
        }

        @Bean
        ShipmentDocumentSelectionService shipmentDocumentSelectionService() {
            return mock(ShipmentDocumentSelectionService.class);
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
    static void start() {
        List<String> properties = new ArrayList<>(V1ChainPostgres.properties(POSTGRES));
        properties.add("app.outbox.confirm-timeout-ms=50");
        ctx = new AnnotationConfigApplicationContext();
        TestPropertyValues.of(properties).applyTo(ctx);
        // user configuration first, auto-configurations after it (the order ApplicationContextRunner uses)
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
        V1ChainPostgres.assertAtTarget(ctx.getBean(DataSource.class));
    }

    @AfterAll
    static void stop() {
        ctx.close();
    }

    @BeforeEach
    void authenticate() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(USER, null, List.of()));
    }

    @AfterEach
    void clearAuthentication() {
        ctx.getBean(LostAckTransactionManager.class).arm(LostAck.NONE);
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ create path

    @Test
    void aCreateWhoseCommitAckIsLostIsReportedFromTheCommittedDocumentAndAResubmissionAddsNothing() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();

        arm(LostAck.COMMIT_THEN_FAIL);
        ShipmentBulkItemResult item = generate(shipment, fx.type).items().get(0);

        assertThat(docs(fx.type)).as("the commit really landed").isEqualTo(1);
        UUID document = documentOf(fx.type);
        assertThat(statuses(fx.type)).containsExactly("PROCESSING");
        assertThat(outboxFor(fx.type)).as("one outbox row").isEqualTo(1);
        assertThat(counter(fx)).as("the number was consumed").isEqualTo(1);
        // the persisted PROCESSING document blocks, so the re-read reports it as in progress, never as queued
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(item.documentId()).isEqualTo(document);
        assertThat(item.retryable()).isFalse();
        assertThat(item.reason()).isNull();
        assertThat(item.documentStatus()).isEqualTo("PROCESSING");

        ShipmentBulkItemResult again = generate(shipment, fx.type).items().get(0);

        assertThat(again.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(again.documentId()).isEqualTo(document);
        assertThat(docs(fx.type)).as("no second document").isEqualTo(1);
        assertThat(outboxFor(fx.type)).isEqualTo(1);
        assertThat(counter(fx)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ retry path

    @Test
    void aBulkRetryWhoseCommitAckIsLostIsNeverReportedRequeuedAndAResubmissionDoesNotRequeueAgain() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();
        UUID document = failedDocument(shipment, fx);
        assertThat(attempts(document)).isEqualTo(1);
        assertThat(outboxForDocument(document)).as("the create row").isEqualTo(1);

        arm(LostAck.COMMIT_THEN_FAIL);
        ShipmentBulkItemResult item = generate(shipment, fx.type).items().get(0);

        assertThat(status(document)).as("the requeue really landed").isEqualTo("PROCESSING");
        assertThat(attempts(document)).isEqualTo(2);
        assertThat(outboxForDocument(document)).as("the create row and one requeue row").isEqualTo(2);
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(item.documentId()).isEqualTo(document);
        assertThat(item.retryable()).isFalse();

        ShipmentBulkItemResult again = generate(shipment, fx.type).items().get(0);

        assertThat(again.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(again.documentId()).isEqualTo(document);
        assertThat(attempts(document)).as("not requeued again").isEqualTo(2);
        assertThat(outboxForDocument(document)).isEqualTo(2);
        assertThat(docs(fx.type)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ retry-all path

    @Test
    void aRetryAllWhoseCommitAckIsLostReportsTheNamedDocumentAsItself() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();
        UUID document = failedDocument(shipment, fx);

        arm(LostAck.COMMIT_THEN_FAIL);
        ShipmentBulkGenerationResponse response = ctx.getBean(ShipmentBulkGenerationService.class)
                .retryFailed(shipment, new ShipmentBulkRetryFailedRequest(null, null));

        assertThat(response.items()).hasSize(1);
        ShipmentBulkItemResult item = response.items().get(0);
        assertThat(status(document)).as("the requeue really landed").isEqualTo("PROCESSING");
        assertThat(attempts(document)).isEqualTo(2);
        assertThat(outboxForDocument(document)).isEqualTo(2);
        // Q-UC: the named document is re-read and reported as itself
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(item.documentId()).isEqualTo(document);
        assertThat(item.retryable()).isFalse();
        assertThat(docs(fx.type)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ the commit really rolled back

    @Test
    void aLostAckWhoseCommitRolledBackIsReportedUncertainAndRetryableWithNothingPersisted() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();

        arm(LostAck.ROLLBACK_THEN_FAIL);
        ShipmentBulkItemResult item = generate(shipment, fx.type).items().get(0);

        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(item.retryable()).isTrue();
        assertThat(item.reason()).isEqualTo("COMMIT_OUTCOME_UNCERTAIN");
        assertThat(item.documentId()).isNull();
        assertThat(docs(fx.type)).isZero();
        assertThat(counter(fx)).as("the number was rolled back").isZero();
        assertThat(outboxFor(fx.type)).isZero();
    }

    // ------------------------------------------------------------------ fixtures and probes

    private record Fx(UUID type, UUID numbering) {
    }

    private static void arm(LostAck mode) {
        ctx.getBean(LostAckTransactionManager.class).arm(mode);
    }

    private static ShipmentBulkGenerationResponse generate(UUID shipment, UUID... types) {
        List<ShipmentBulkItemRequest> items = new ArrayList<>();
        for (UUID type : types) {
            items.add(new ShipmentBulkItemRequest(type, null, null, null, null, null));
        }
        return ctx.getBean(ShipmentBulkGenerationService.class).generate(shipment,
                new ShipmentBulkGenerationRequest(items));
    }

    /** A document created by a bulk request and then failed by the consumer's own transition (attempt 1). */
    private static UUID failedDocument(UUID shipment, Fx fx) {
        ShipmentBulkItemResult created = generate(shipment, fx.type).items().get(0);
        assertThat(created.outcome()).isEqualTo(BulkItemOutcome.QUEUED);
        UUID id = created.documentId();
        assertThat(ctx.getBean(GeneratedDocumentService.class).markGenerationFailed(id, 1, "x")).isTrue();
        return id;
    }

    private static UUID seedShipment() throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'S02B')", customer,
                    "C" + customer.toString().substring(0, 8));
            update(c, "INSERT INTO edms.shipments (id, shipment_number, customer_id) VALUES (?, ?, ?)", shipment,
                    "S" + shipment.toString().substring(0, 8), customer);
        }
        return shipment;
    }

    private static Fx seedType() throws SQLException {
        UUID type = UUID.randomUUID();
        UUID numbering = UUID.randomUUID();
        UUID template = UUID.randomUUID();
        String code = "OK" + type.toString().substring(0, 8).toUpperCase();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'S02B')", type, code);
            update(c, """
                    INSERT INTO edms.numbering_configurations
                        (id, document_type_id, prefix, sequence_start, current_sequence, padding, reset_policy)
                    VALUES (?, ?, ?, 1, 0, 6, 'NEVER')""", numbering, type, code);
            update(c, "INSERT INTO edms.templates (id, document_type_id, name, format) VALUES (?, ?, 'T', 'EXCEL')",
                    template, type);
            update(c, """
                    INSERT INTO edms.template_versions (id, template_id, version_number, status, source_type)
                    VALUES (?, ?, 1, 'PUBLISHED', 'UPLOADED_EXCEL')""", UUID.randomUUID(), template);
        }
        return new Fx(type, numbering);
    }

    private static int docs(UUID type) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + type + "'"));
    }

    private static UUID documentOf(UUID type) throws SQLException {
        return UUID.fromString(one("SELECT id FROM edms.generated_documents WHERE document_type_id = '" + type + "'"));
    }

    private static List<String> statuses(UUID type) throws SQLException {
        List<String> found = new ArrayList<>();
        try (Connection c = raw(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT status FROM edms.generated_documents WHERE document_type_id = '" + type + "'")) {
            while (rs.next()) {
                found.add(rs.getString(1));
            }
        }
        return found;
    }

    private static String status(UUID document) throws SQLException {
        return one("SELECT status FROM edms.generated_documents WHERE id = '" + document + "'");
    }

    private static int attempts(UUID document) throws SQLException {
        return Integer.parseInt(
                one("SELECT generation_attempts FROM edms.generated_documents WHERE id = '" + document + "'"));
    }

    private static long counter(Fx fx) throws SQLException {
        return Long.parseLong(
                one("SELECT current_sequence FROM edms.numbering_configurations WHERE id = '" + fx.numbering + "'"));
    }

    private static int outboxFor(UUID type) throws SQLException {
        return Integer.parseInt(one("""
                SELECT count(*) FROM edms.outbox_messages o JOIN edms.generated_documents d ON d.id = o.aggregate_id
                WHERE d.document_type_id = '""" + type + "'"));
    }

    private static int outboxForDocument(UUID document) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.outbox_messages WHERE aggregate_id = '" + document + "'"));
    }

    private static Connection raw() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static String one(String sql) throws SQLException {
        try (Connection c = raw(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            return ps.executeUpdate();
        }
    }
}
