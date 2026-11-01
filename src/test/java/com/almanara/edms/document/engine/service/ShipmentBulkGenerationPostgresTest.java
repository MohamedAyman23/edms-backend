package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import java.util.ArrayList;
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
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.CreateCommand;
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
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;
import com.almanara.edms.support.V1ChainPostgres;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 S-05: the bulk orchestrator against a real PostgreSQL and a real transaction manager. Unit tests prove the
 * orchestration with mocks; this proves what only the database can: that each item's document, number, outbox row and
 * counter increment commit or roll back together, and that one item never disturbs another.
 *
 * <p>
 * Boundaries of what this class establishes:
 * <ul>
 * <li>Flyway applies {@code classpath:db/migration} up to target 32 ({@link V1ChainPostgres}), so the disposable,
 * loopback-bound container is at exactly V1 through V32, checked after start; V33 (the parked ledger) is not applied.</li>
 * <li>The only DDL this class adds is a test trigger on {@code outbox_messages}, created inside the container.</li>
 * <li>Mocked: file storage, the data fetcher, the data-access guard, signatures, the engine, RabbitMQ, the saved
 * selection service (every request names its items), and {@code resolveShipmentTables} (the shipment tables are not
 * the subject here). The orchestrator, the executor, the numbering and document services, the outbox publisher, the
 * runner and all repositories are real.</li>
 * <li>The fault scenario's items carry one selection each ({@code customers}, a random row id; the fetcher mock
 * reports no missing rows), which the executor persists in the item's transaction, so selection rollback is asserted
 * with the document, number and outbox row. The selection is written by the real code, never seeded.</li>
 * <li>The datasource and Flyway connection are both set explicitly to the container's JDBC URL, and the test's
 * property source has the highest precedence, so no environment variable or file can redirect either.</li>
 * <li>The injected fault rolls the item back at the database. Hibernate defers the outbox insert to the flush and
 * nothing flushes after it in the item body, so the fault surfaces at the commit: an {@code UNCERTAIN} commit, re-read
 * to {@code COMMIT_OUTCOME_UNCERTAIN}, retryable (pinned, S-02b / AUD-13).</li>
 * </ul>
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentBulkGenerationPostgresTest {

    private static final String USER = "tester";
    private static final String FAULT_PREFIX = "FAULT";
    private static final String SELECTED_TABLE = "customers";
    private static final List<TableData> TABLES = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    private static AnnotationConfigApplicationContext ctx;

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, GeneratedDocumentService.class,
            GeneratedDocumentMapperImpl.class, NumberingService.class, NumberingConfigurationMapperImpl.class,
            DocumentSelectionService.class, DocumentSelectionMapperImpl.class, DocumentTypeReadiness.class,
            ShipmentBulkItemExecutor.class, BulkTransactionRunner.class, OutboxMessagePublisher.class,
            AuditLogService.class, ShipmentCustomValuesService.class, ShipmentBulkGenerationService.class })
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
            when(fetcher.isTableRegistered("shipments")).thenReturn(true);
            // the selection of the fault scenario: registered, resolvable, no missing rows (countMissingRows is 0)
            when(fetcher.isTableRegistered(SELECTED_TABLE)).thenReturn(true);
            doReturn((Class) Object.class).when(fetcher).resolveEntityClass(SELECTED_TABLE);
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
    static void start() throws SQLException {
        ctx = new AnnotationConfigApplicationContext();
        // V1-V32 on a loopback-bound disposable container (decisions 18, R9-Q2/R9-Q3 option c)
        List<String> properties = new ArrayList<>(V1ChainPostgres.properties(POSTGRES));
        properties.addAll(List.of("app.outbox.confirm-timeout-ms=50"));
        TestPropertyValues.of(properties.toArray(String[]::new)).applyTo(ctx);
        // user configuration first, auto-configurations after it (the order ApplicationContextRunner uses)
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
        V1ChainPostgres.assertAtTarget(ctx.getBean(DataSource.class));
        installFaultTrigger();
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
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ partial success

    @Test
    void twoRejectedItemsDoNotStopTheOthersAndConsumeNoNumber() throws Exception {
        UUID shipment = seedShipment();
        Fx first = seedType("OK");
        Fx second = seedType("OK");
        Fx third = seedType("OK");
        Fx noTemplate = seedTypeWithoutTemplate("NOTPL");
        UUID unknown = UUID.randomUUID();

        ShipmentBulkGenerationResponse response = generate(shipment, first.type, noTemplate.type, second.type, unknown,
                third.type);

        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome).containsExactly(BulkItemOutcome.QUEUED,
                BulkItemOutcome.REJECTED, BulkItemOutcome.QUEUED, BulkItemOutcome.REJECTED, BulkItemOutcome.QUEUED);
        assertThat(response.items().get(1).reason()).isEqualTo("NO_TEMPLATE");
        assertThat(response.items().get(3).reason()).isEqualTo("TYPE_NOT_FOUND");
        for (Fx created : List.of(first, second, third)) {
            assertThat(docs(created.type)).isEqualTo(1);
            assertThat(counter(created)).as("one number consumed").isEqualTo(1);
            assertThat(outboxFor(created.type)).as("one outbox row per queued item").isEqualTo(1);
            assertThat(statuses(created.type)).containsExactly("PROCESSING");
        }
        assertThat(docs(noTemplate.type)).isZero();
        assertThat(counter(noTemplate)).as("a rejected item consumes no number").isZero();
        assertThat(outboxFor(noTemplate.type)).isZero();
        assertThat(orphanOutbox()).isZero();
    }

    @Test
    void aResubmissionReportsTheExistingDocumentsAndWritesNothingNew() throws Exception {
        UUID shipment = seedShipment();
        Fx first = seedType("OK");
        Fx second = seedType("OK");
        generate(shipment, first.type, second.type);

        ShipmentBulkGenerationResponse again = generate(shipment, first.type, second.type);

        assertThat(again.items()).extracting(ShipmentBulkItemResult::outcome)
                .containsOnly(BulkItemOutcome.IN_PROGRESS);
        for (Fx fx : List.of(first, second)) {
            assertThat(docs(fx.type)).isEqualTo(1);
            assertThat(counter(fx)).isEqualTo(1);
            assertThat(outboxFor(fx.type)).isEqualTo(1);
        }
    }

    // ------------------------------------------------------------------ fault after number allocation

    @Test
    void aFaultAfterTheNumberWasAllocatedRollsBackTheDocumentTheNumberAndTheOutboxRow() throws Exception {
        UUID shipment = seedShipment();
        Fx before = seedType("OK");
        Fx faulty = seedType(FAULT_PREFIX);
        Fx after = seedType("OK");

        ShipmentBulkGenerationResponse response = generateWithSelection(shipment, before.type, faulty.type, after.type);

        List<ShipmentBulkItemResult> items = response.items();
        assertThat(items).extracting(ShipmentBulkItemResult::outcome).containsExactly(BulkItemOutcome.QUEUED,
                BulkItemOutcome.FAILED_TO_QUEUE, BulkItemOutcome.QUEUED);
        assertThat(items.get(1).retryable()).isTrue();
        assertThat(items.get(1).reason()).isEqualTo("COMMIT_OUTCOME_UNCERTAIN");
        assertThat(items.get(1).documentId()).isNull();
        // the faulty item left no trace: no document, no counter increment, no outbox row
        assertThat(docs(faulty.type)).isZero();
        assertThat(counter(faulty)).isZero();
        assertThat(outboxFor(faulty.type)).isZero();
        assertThat(selectionsFor(faulty.type)).as("the selection saved before the fault rolled back too").isZero();
        // the earlier and the later items committed intact
        for (Fx intact : List.of(before, after)) {
            assertThat(docs(intact.type)).isEqualTo(1);
            assertThat(counter(intact)).isEqualTo(1);
            assertThat(outboxFor(intact.type)).isEqualTo(1);
            assertThat(selectionsFor(intact.type)).as("the committed items keep their selection").isEqualTo(1);
        }
        assertThat(orphanOutbox()).isZero();
    }

    @Test
    void theNumberOfARolledBackItemIsReusedByTheNextAttempt() throws Exception {
        UUID shipment = seedShipment();
        Fx faulty = seedType(FAULT_PREFIX);
        generate(shipment, faulty.type);
        assertThat(counter(faulty)).isZero();

        removeFault(faulty);
        ShipmentBulkGenerationResponse retried = generate(shipment, faulty.type);

        assertThat(retried.items().get(0).outcome()).isEqualTo(BulkItemOutcome.QUEUED);
        assertThat(retried.items().get(0).documentNumber()).isNotBlank();
        assertThat(counter(faulty)).isEqualTo(1);
        assertThat(outboxFor(faulty.type)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ duplicate found after the number

    @Test
    void aDuplicateFoundUnderTheLockAfterTheNumberWasTakenRollsTheNumberBack() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType("OK");
        UUID existing = seedDocument(shipment, fx, "COMPLETED", "EXISTING-1");
        ShipmentBulkItemExecutor executor = ctx.getBean(ShipmentBulkItemExecutor.class);
        BulkTransactionRunner runner = ctx.getBean(BulkTransactionRunner.class);

        // the orchestrator's cheap read is skipped on purpose: this is the race window, a document committed
        // between that read and the shipment lock
        RunOutcome<ItemDecision> run = runner.run(() -> executor.decideCreate(new CreateCommand(shipment, fx.type,
                "EXCEL", false, null, USER, Map.of(), List.of(), TABLES)), ItemDecision::mustRollBack);

        assertThat(run.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(run.result().outcome()).isEqualTo(ItemDecision.Outcome.ALREADY_EXISTS);
        assertThat(run.result().document().getId()).isEqualTo(existing);
        assertThat(run.result().mustRollBack()).isTrue();
        assertThat(docs(fx.type)).as("only the existing document").isEqualTo(1);
        assertThat(counter(fx)).as("the number taken by the attempt was rolled back").isZero();
        assertThat(outboxFor(fx.type)).isZero();
    }

    // ------------------------------------------------------------------ the 50-item boundary

    @Test
    void fiftyAcceptedItemsAreAllQueuedEachInItsOwnTransaction() throws Exception {
        UUID shipment = seedShipment();
        List<Fx> fixtures = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            fixtures.add(seedType("OK"));
        }

        ShipmentBulkGenerationResponse response = generate(shipment,
                fixtures.stream().map(f -> f.type).toArray(UUID[]::new));

        assertThat(response.items()).hasSize(50);
        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome).containsOnly(BulkItemOutcome.QUEUED);
        for (Fx fx : fixtures) {
            assertThat(docs(fx.type)).isEqualTo(1);
            assertThat(counter(fx)).isEqualTo(1);
            assertThat(outboxFor(fx.type)).isEqualTo(1);
        }
        assertThat(orphanOutbox()).isZero();
    }

    @Test
    void fiftyOneItemsAreRejectedAsAWholeAndNothingIsWritten() throws Exception {
        UUID shipment = seedShipment();
        List<Fx> fixtures = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            fixtures.add(seedType("OK"));
        }

        assertThatThrownBy(() -> generate(shipment, fixtures.stream().map(f -> f.type).toArray(UUID[]::new)))
                .isInstanceOf(BadRequestException.class);

        for (Fx fx : fixtures) {
            assertThat(docs(fx.type)).isZero();
            assertThat(counter(fx)).isZero();
            assertThat(outboxFor(fx.type)).isZero();
        }
    }

    // ------------------------------------------------------------------ fixtures and probes

    private record Fx(UUID type, String code, UUID numbering) {
    }

    private static ShipmentBulkGenerationResponse generate(UUID shipment, UUID... types) {
        List<ShipmentBulkItemRequest> items = new ArrayList<>();
        for (UUID type : types) {
            items.add(new ShipmentBulkItemRequest(type, null, null, null, null, null));
        }
        return ctx.getBean(ShipmentBulkGenerationService.class).generate(shipment,
                new ShipmentBulkGenerationRequest(items));
    }

    /** Every item carries one selection, which the executor persists inside the item's transaction. */
    private static ShipmentBulkGenerationResponse generateWithSelection(UUID shipment, UUID... types) {
        List<ShipmentBulkItemRequest> items = new ArrayList<>();
        for (UUID type : types) {
            items.add(new ShipmentBulkItemRequest(type, null, null, null, null,
                    List.of(new SelectionRequest(SELECTED_TABLE, List.of(UUID.randomUUID()), List.of("company_name")))));
        }
        return ctx.getBean(ShipmentBulkGenerationService.class).generate(shipment,
                new ShipmentBulkGenerationRequest(items));
    }

    private static UUID seedShipment() throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'S05')", customer,
                    "C" + customer.toString().substring(0, 8));
            update(c, "INSERT INTO edms.shipments (id, shipment_number, customer_id) VALUES (?, ?, ?)", shipment,
                    "S" + shipment.toString().substring(0, 8), customer);
        }
        return shipment;
    }

    private static Fx seedType(String codePrefix) throws SQLException {
        return seedType(codePrefix, true);
    }

    private static Fx seedTypeWithoutTemplate(String codePrefix) throws SQLException {
        return seedType(codePrefix, false);
    }

    private static Fx seedType(String codePrefix, boolean withTemplate) throws SQLException {
        UUID type = UUID.randomUUID();
        UUID numbering = UUID.randomUUID();
        String code = codePrefix + type.toString().substring(0, 8).toUpperCase();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'S05')", type, code);
            update(c, """
                    INSERT INTO edms.numbering_configurations
                        (id, document_type_id, prefix, sequence_start, current_sequence, padding, reset_policy)
                    VALUES (?, ?, ?, 1, 0, 6, 'NEVER')""", numbering, type, numberingPrefix(code));
            if (withTemplate) {
                UUID template = UUID.randomUUID();
                update(c, "INSERT INTO edms.templates (id, document_type_id, name, format) VALUES (?, ?, 'T', 'EXCEL')",
                        template, type);
                update(c, """
                        INSERT INTO edms.template_versions (id, template_id, version_number, status, source_type)
                        VALUES (?, ?, 1, 'PUBLISHED', 'UPLOADED_EXCEL')""", UUID.randomUUID(), template);
            }
        }
        return new Fx(type, code, numbering);
    }

    /** numbering_configurations.prefix is VARCHAR(10); the prefix keeps the type code's leading, random part. */
    private static String numberingPrefix(String code) {
        return code.length() > 10 ? code.substring(0, 10) : code;
    }

    /** An existing document of the type, written as a committed request would have left it. */
    private static UUID seedDocument(UUID shipment, Fx fx, String status, String number) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, """
                    INSERT INTO edms.generated_documents
                        (id, document_type_id, shipment_id, document_number, status, file_name, storage_key)
                    VALUES (?, ?, ?, ?, ?, 'existing.xlsx', ?)""", id, fx.type, shipment, number, status,
                    "s05/" + id);
        }
        return id;
    }

    /**
     * The test trigger: an outbox row for a document of a FAULT type is refused, as an injected database fault. It is a
     * deferred constraint trigger, so the fault is raised by the COMMIT itself (a commit-time failure: the item body
     * flushes before it reports QUEUED, DEC-08b-5, so an immediate trigger would fail inside the body instead).
     */
    private static void installFaultTrigger() throws SQLException {
        try (Connection c = raw(); Statement st = c.createStatement()) {
            st.execute("""
                    CREATE FUNCTION edms.s05_outbox_fault() RETURNS trigger AS $$
                    BEGIN
                        IF EXISTS (SELECT 1 FROM edms.generated_documents d
                                   JOIN edms.document_types t ON t.id = d.document_type_id
                                   WHERE d.id = NEW.aggregate_id AND t.code LIKE '%s%%') THEN
                            RAISE EXCEPTION 'S05 injected fault' USING ERRCODE = '40001';
                        END IF;
                        RETURN NEW;
                    END
                    $$ LANGUAGE plpgsql""".formatted(FAULT_PREFIX));
            st.execute("""
                    CREATE CONSTRAINT TRIGGER s05_outbox_fault AFTER INSERT OR UPDATE ON edms.outbox_messages
                    DEFERRABLE INITIALLY DEFERRED
                    FOR EACH ROW EXECUTE FUNCTION edms.s05_outbox_fault()""");
        }
    }

    /** Turns the fault off for one type by renaming it, so the next attempt is a plain one. */
    private static void removeFault(Fx fx) throws SQLException {
        try (Connection c = raw()) {
            update(c, "UPDATE edms.document_types SET code = ? WHERE id = ?", "FIXED" + fx.type.toString().substring(0, 8),
                    fx.type);
        }
    }

    private static int docs(UUID type) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + type + "'"));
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

    private static int selectionsFor(UUID type) throws SQLException {
        return Integer.parseInt(one("""
                SELECT count(*) FROM edms.document_selections s
                JOIN edms.generated_documents d ON d.id = s.generated_document_id
                WHERE d.document_type_id = '""" + type + "'"));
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

    private static int orphanOutbox() throws SQLException {
        return Integer.parseInt(one("""
                SELECT count(*) FROM edms.outbox_messages o WHERE o.type = 'DOCUMENT_GENERATION'
                  AND NOT EXISTS (SELECT 1 FROM edms.generated_documents d WHERE d.id = o.aggregate_id)"""));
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
