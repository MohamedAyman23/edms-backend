package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.messaging.DocumentGenerationConsumer;
import com.almanara.edms.document.generated.GeneratedDocumentMapperImpl;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.numbering.NumberingConfigurationMapperImpl;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionMapperImpl;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.selection.ShipmentGenerationAccess;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.document.type.ShipmentDefaultsService;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.finance.document.service.FinancialDocumentService;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.EffectiveSelection;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService.Caller;
import com.almanara.edms.support.V1ChainPostgres;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 S-09 (AUD-15, AUD-22, decisions S07-D8): what the bulk path freezes, and that it stays frozen, against a
 * real PostgreSQL at the V1-V32 chain ({@link V1ChainPostgres}).
 *
 * <p>
 * Real here: the data fetcher, the data resolver, the numbering, document, selection, shipment-selection and
 * shipment-defaults services, the executor, the runner, the outbox publisher, the generation transaction service and
 * every repository, so the snapshot is built from real table data. Mocked: RabbitMQ, file storage, the engine,
 * financial recording, signatures, the data-access guard, the shipment read-authority check and the code generator.
 *
 * <p>
 * What is not covered: the template rendering inside {@code DocumentEngineService} and RabbitMQ. The automatic retry
 * is covered at the consumer's {@code process} method, which is what a redelivery or the outbox poller's republication
 * invokes with the same message; the engine is a mock that, on each delivery, loads the data through the real
 * {@link DocumentGenerationTransactionService#loadAndRender} (the engine's data path) and fails once, then succeeds.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentBulkSnapshotConsistencyPostgresTest {

    private static final String USER = "tester";
    private static final AtomicInteger COUNTRY_SEQ = new AtomicInteger();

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
            AuditLogService.class, ShipmentCustomValuesService.class, ShipmentBulkGenerationService.class,
            DataFetcherService.class, DocumentDataResolver.class, ShipmentDocumentSelectionService.class,
            ShipmentDefaultsService.class, DocumentGenerationTransactionService.class })
    static class TestConfig {

        @Bean
        FinancialDocumentService financialDocumentService() {
            return mock(FinancialDocumentService.class);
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
        ShipmentGenerationAccess shipmentGenerationAccess() {
            ShipmentGenerationAccess access = mock(ShipmentGenerationAccess.class);
            when(access.missingReadAuthorities(any())).thenReturn(List.of());
            return access;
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
        ctx = new AnnotationConfigApplicationContext();
        TestPropertyValues.of(V1ChainPostgres.properties(POSTGRES)).and("app.outbox.confirm-timeout-ms=50")
                .applyTo(ctx);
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
        reset(ctx.getBean(DocumentEngineService.class));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ 1. the snapshot stays frozen

    @Test
    void editsToTheShipmentAndToMasterDataAfterTheCommitDoNotChangeTheFrozenSnapshot() throws Exception {
        UUID customer = seedCustomer("ORIGINAL-NAME");
        UUID shipment = seedShipment(customer, "VESSEL-A");
        Fx fx = seedType("OK");

        ShipmentBulkGenerationResponse response = generate(shipment,
                List.of(new SelectionRequest("customers", List.of(customer), List.of("companyName"))), fx.type);

        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome).containsExactly(BulkItemOutcome.QUEUED);
        assertThat(outboxFor(fx.type)).as("exactly one outbox row for the committed item").isEqualTo(1);
        UUID doc = documentOf(fx.type);
        String before = snapshotText(doc);
        assertThat(before).contains("ORIGINAL-NAME").contains("VESSEL-A");
        assertThat(one("SELECT synced::text FROM edms.generated_documents WHERE id = '" + doc + "'"))
                .as("the document stopped following its sources").isEqualTo("false");

        try (Connection c = raw()) {
            update(c, "UPDATE edms.shipments SET vessel = 'VESSEL-B', notes = 'edited', updated_at = now() WHERE id = ?",
                    shipment);
            update(c, "UPDATE edms.customers SET company_name = 'RENAMED-NAME', updated_at = now() WHERE id = ?",
                    customer);
        }

        assertThat(snapshotText(doc)).as("the stored snapshot").isEqualTo(before);
        List<TableData> rendered = ctx.getBean(GeneratedDocumentService.class).getData(doc);
        assertThat(valueOf(rendered, "customers", "companyName")).isEqualTo("ORIGINAL-NAME");
        assertThat(valueOf(rendered, "shipments", "vessel")).isEqualTo("VESSEL-A");
        // control: live reads do see the edits, so the unchanged snapshot above is not an artifact of the update
        List<TableData> live = ctx.getBean(DocumentDataResolver.class).resolveShipmentTables(shipment);
        assertThat(valueOf(live, "shipments", "vessel")).isEqualTo("VESSEL-B");
    }

    // ------------------------------------------------------------------ 2. saved selection vs the defaults

    @Test
    void aSavedShipmentSelectionSurvivesReplacingTheDefaultsAndIsWhatTheNextBulkGenerateUses() throws Exception {
        UUID shipment = seedShipment(seedCustomer("SEL"), "V");
        UUID other = seedShipment(seedCustomer("SEL-OTHER"), "V");
        Fx a = seedType("OK");
        Fx b = seedType("OK");
        Fx c = seedType("OK");
        Fx d = seedType("OK");
        Caller caller = new Caller(true, true);
        ShipmentDocumentSelectionService selections = ctx.getBean(ShipmentDocumentSelectionService.class);
        ShipmentDefaultsService defaults = ctx.getBean(ShipmentDefaultsService.class);

        selections.replace(shipment, List.of(a.type, b.type), caller);
        defaults.replace(List.of(c.type), true);
        defaults.replace(List.of(d.type), true); // a different set again

        assertThat(selectionTypes(shipment)).containsExactlyInAnyOrder(a.type, b.type);
        EffectiveSelection effective = selections.effectiveTypes(shipment);
        assertThat(effective.source()).isEqualTo(ShipmentDocumentSelectionService.SOURCE_SAVED);
        assertThat(effective.documentTypeIds()).containsExactlyInAnyOrder(a.type, b.type);
        // control: a shipment without a saved selection follows the replaced defaults
        EffectiveSelection followed = selections.effectiveTypes(other);
        assertThat(followed.source()).isEqualTo(ShipmentDocumentSelectionService.SOURCE_DEFAULTS);
        assertThat(followed.documentTypeIds()).containsExactly(d.type);

        ShipmentBulkGenerationResponse response = ctx.getBean(ShipmentBulkGenerationService.class).generate(shipment,
                null);

        assertThat(response.items()).extracting(ShipmentBulkItemResult::documentTypeId)
                .containsExactlyInAnyOrder(a.type, b.type);
        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome).containsOnly(BulkItemOutcome.QUEUED);
        assertThat(docs(a.type)).isEqualTo(1);
        assertThat(docs(b.type)).isEqualTo(1);
        assertThat(docs(c.type)).as("an old default is not generated").isZero();
        assertThat(docs(d.type)).as("the new default is not generated for a shipment with a saved selection").isZero();
    }

    // ------------------------------------------------------------------ 3. automatic retry keeps the snapshot

    @Test
    void anAutomaticRetryOfTheSameDeliveryKeepsTheSnapshotAndAStaleAttemptIsRejected() throws Exception {
        UUID customer = seedCustomer("RETRY-ORIGINAL");
        UUID shipment = seedShipment(customer, "VESSEL-A");
        Fx fx = seedType("OK");
        generate(shipment, List.of(new SelectionRequest("customers", List.of(customer), List.of("companyName"))),
                fx.type);
        UUID doc = documentOf(fx.type);
        String before = snapshotText(doc);
        int attempt = Integer.parseInt(one("SELECT generation_attempts FROM edms.generated_documents WHERE id = '"
                + doc + "'"));
        assertThat(attempt).isEqualTo(1);
        assertThat(one("SELECT status FROM edms.generated_documents WHERE id = '" + doc + "'")).isEqualTo("PROCESSING");
        try (Connection c = raw()) {
            update(c, "UPDATE edms.customers SET company_name = 'RETRY-RENAMED', updated_at = now() WHERE id = ?",
                    customer);
        }

        DocumentEngineService engine = ctx.getBean(DocumentEngineService.class);
        DocumentGenerationTransactionService loader = ctx.getBean(DocumentGenerationTransactionService.class);
        List<List<TableData>> renderedTables = new ArrayList<>();
        // each delivery loads its data the way the engine does; the first one then fails transiently
        when(engine.generateDocument(any(UUID.class), anyString(), any(), any(), anyInt())).thenAnswer(invocation -> {
            renderedTables.add(loader.loadAndRender(invocation.getArgument(0), DocumentFormat.EXCEL).context().tables());
            if (renderedTables.size() == 1) {
                throw new IllegalStateException("transient");
            }
            return null;
        });
        DocumentGenerationConsumer consumer = new DocumentGenerationConsumer(engine,
                ctx.getBean(GeneratedDocumentService.class));
        DocumentGenerationMessage message = new DocumentGenerationMessage(UUID.randomUUID(), null, doc, "EXCEL", USER,
                false, null, attempt);

        // first delivery fails with a non-permanent error: it propagates, so the container redelivers it
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message))
                .isInstanceOf(IllegalStateException.class);
        assertThat(snapshotText(doc)).as("snapshot after the failed delivery").isEqualTo(before);
        assertThat(one("SELECT generation_attempts FROM edms.generated_documents WHERE id = '" + doc + "'"))
                .as("a redelivery is not a new attempt").isEqualTo("1");

        // the redelivery of the same message (what the poller's republication also is)
        consumer.process(message);
        verify(engine, times(2)).generateDocument(doc, "EXCEL", null, USER, attempt);
        assertThat(snapshotText(doc)).as("snapshot after the redelivery").isEqualTo(before);
        assertThat(renderedTables).hasSize(2);
        for (List<TableData> tables : renderedTables) {
            assertThat(valueOf(tables, "customers", "companyName"))
                    .as("each delivery renders the frozen data, not the edited customer").isEqualTo("RETRY-ORIGINAL");
            assertThat(valueOf(tables, "shipments", "vessel")).isEqualTo("VESSEL-A");
        }
        // control: a live resolution does see the edit, so the frozen render above is not an artifact of the update
        String liveName = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class))
                .execute(status -> valueOf(ctx.getBean(DocumentDataResolver.class)
                        .resolve(ctx.getBean(GeneratedDocumentRepository.class).findById(doc).orElseThrow()),
                        "customers", "companyName"));
        assertThat(liveName).isEqualTo("RETRY-RENAMED");
        assertThat(outboxFor(fx.type)).as("no second outbox row is written by a redelivery").isEqualTo(1);

        // attempt checks: a delivery of an earlier or later attempt is ignored and touches nothing
        consumer.process(new DocumentGenerationMessage(UUID.randomUUID(), null, doc, "EXCEL", USER, false, null,
                attempt - 1));
        consumer.process(new DocumentGenerationMessage(UUID.randomUUID(), null, doc, "EXCEL", USER, false, null,
                attempt + 1));
        verify(engine, times(2)).generateDocument(any(UUID.class), anyString(), any(), any(), anyInt());
        verify(engine, times(2)).validateBeforeGeneration(any(UUID.class), anyString());
        assertThat(one("SELECT status FROM edms.generated_documents WHERE id = '" + doc + "'")).isEqualTo("PROCESSING");
        assertThat(snapshotText(doc)).isEqualTo(before);
    }

    // ------------------------------------------------------------------ 4. snapshot parity with resolve()

    @Test
    void theBulkSnapshotAndResolveProduceTheSameTablesInTheSameOrderWithTwoSelections() throws Exception {
        UUID customer = seedCustomer("PARITY-CUSTOMER");
        UUID shipment = seedShipment(customer, "VESSEL-P");
        UUID country = seedCountry("PARITY-COUNTRY");
        Fx countriesFirst = seedType("OK");
        Fx customersFirst = seedType("OK");
        SelectionRequest countries = new SelectionRequest("countries", List.of(country), List.of("name", "isoCode"));
        SelectionRequest customers = new SelectionRequest("customers", List.of(customer), List.of("companyName"));

        generate(shipment, List.of(countries, customers), countriesFirst.type);
        generate(shipment, List.of(customers, countries), customersFirst.type);

        // AUD-22 (owner decision): selections are ordered by table name, whatever the request order
        assertParity(shipment, documentOf(countriesFirst.type), List.of("countries", "customers", "shipments"));
        assertParity(shipment, documentOf(customersFirst.type), List.of("countries", "customers", "shipments"));
    }

    /**
     * The bulk path composes the snapshot from the selections the save returned; {@code resolve()} reads the stored
     * selections back. Both must give the same tables in the same order (AUD-22). Content: the in-memory composition is
     * compared with {@code resolve()} exactly; the stored (JSON round-tripped) snapshot is compared on table order, row
     * counts, column names and every text, boolean and id value.
     */
    private static void assertParity(UUID shipment, UUID docId, List<String> expectedLeadingOrder) {
        record Result(List<TableData> stored, List<TableData> resolved, List<TableData> composed) {
        }
        Result result = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class)).execute(status -> {
            GeneratedDocument doc = ctx.getBean(GeneratedDocumentRepository.class).findById(docId).orElseThrow();
            DocumentDataResolver resolver = ctx.getBean(DocumentDataResolver.class);
            List<DocumentSelection> selections = ctx.getBean(DocumentSelectionRepository.class)
                    .findByGeneratedDocumentIdAndActiveTrue(docId);
            return new Result(new ArrayList<>(doc.getDataSnapshot()), resolver.resolve(doc),
                    resolver.composeWithShipmentTables(selections, resolver.resolveShipmentTables(shipment)));
        });

        List<String> storedOrder = result.stored().stream().map(TableData::tableName).toList();
        List<String> resolvedOrder = result.resolved().stream().map(TableData::tableName).toList();
        assertThat(storedOrder).as("stored snapshot table order vs resolve() order").isEqualTo(resolvedOrder);
        assertThat(storedOrder).startsWith(expectedLeadingOrder.toArray(String[]::new));
        assertThat(result.composed()).as("composeWithShipmentTables vs resolve()").isEqualTo(result.resolved());
        for (int i = 0; i < result.stored().size(); i++) {
            List<Map<String, Object>> storedRows = result.stored().get(i).rows();
            List<Map<String, Object>> resolvedRows = result.resolved().get(i).rows();
            String table = storedOrder.get(i);
            assertThat(storedRows).as("row count of " + table).hasSameSizeAs(resolvedRows);
            for (int r = 0; r < storedRows.size(); r++) {
                assertThat(storedRows.get(r).keySet()).as("columns of " + table).isEqualTo(resolvedRows.get(r).keySet());
                for (Map.Entry<String, Object> entry : resolvedRows.get(r).entrySet()) {
                    Object value = entry.getValue();
                    if (value instanceof String || value instanceof Boolean || value instanceof UUID) {
                        assertThat(String.valueOf(storedRows.get(r).get(entry.getKey())))
                                .as(table + "." + entry.getKey()).isEqualTo(String.valueOf(value));
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ fixtures and probes

    private record Fx(UUID type, String code, UUID numbering) {
    }

    private static ShipmentBulkGenerationResponse generate(UUID shipment, List<SelectionRequest> selections,
            UUID... types) {
        List<ShipmentBulkItemRequest> items = new ArrayList<>();
        for (UUID type : types) {
            items.add(new ShipmentBulkItemRequest(type, null, null, null, null, selections));
        }
        return ctx.getBean(ShipmentBulkGenerationService.class).generate(shipment,
                new ShipmentBulkGenerationRequest(items));
    }

    private static UUID seedCustomer(String companyName) throws SQLException {
        UUID customer = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, ?)", customer,
                    "C" + customer.toString().substring(0, 8), companyName);
        }
        return customer;
    }

    private static UUID seedShipment(UUID customer, String vessel) throws SQLException {
        UUID shipment = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.shipments (id, shipment_number, customer_id, vessel) VALUES (?, ?, ?, ?)",
                    shipment, "S" + shipment.toString().substring(0, 8), customer, vessel);
        }
        return shipment;
    }

    private static UUID seedCountry(String name) throws SQLException {
        UUID country = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.countries (id, name, iso_code) VALUES (?, ?, ?)", country,
                    name + "-" + country.toString().substring(0, 8), String.format("%03X", COUNTRY_SEQ.incrementAndGet()));
        }
        return country;
    }

    private static Fx seedType(String codePrefix) throws SQLException {
        UUID type = UUID.randomUUID();
        UUID numbering = UUID.randomUUID();
        String code = codePrefix + type.toString().substring(0, 8).toUpperCase();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'S09')", type, code);
            update(c, """
                    INSERT INTO edms.numbering_configurations
                        (id, document_type_id, prefix, sequence_start, current_sequence, padding, reset_policy)
                    VALUES (?, ?, ?, 1, 0, 6, 'NEVER')""", numbering, type, code.length() > 10 ? code.substring(0, 10) : code);
            UUID template = UUID.randomUUID();
            update(c, "INSERT INTO edms.templates (id, document_type_id, name, format) VALUES (?, ?, 'T', 'EXCEL')",
                    template, type);
            update(c, """
                    INSERT INTO edms.template_versions (id, template_id, version_number, status, source_type)
                    VALUES (?, ?, 1, 'PUBLISHED', 'UPLOADED_EXCEL')""", UUID.randomUUID(), template);
        }
        return new Fx(type, code, numbering);
    }

    /** The first value of {@code key} in the first row of {@code table}, as a string; null when absent. */
    private static String valueOf(List<TableData> tables, String table, String key) {
        return tables.stream().filter(t -> t.tableName().equals(table)).findFirst()
                .flatMap(t -> t.rows().stream().findFirst()).map(row -> row.get(key)).map(String::valueOf).orElse(null);
    }

    private static UUID documentOf(UUID type) throws SQLException {
        return UUID.fromString(one("SELECT id FROM edms.generated_documents WHERE document_type_id = '" + type + "'"));
    }

    private static String snapshotText(UUID doc) throws SQLException {
        return one("SELECT data_snapshot::text FROM edms.generated_documents WHERE id = '" + doc + "'");
    }

    private static int docs(UUID type) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + type + "'"));
    }

    private static int outboxFor(UUID type) throws SQLException {
        return Integer.parseInt(one("""
                SELECT count(*) FROM edms.outbox_messages o JOIN edms.generated_documents d ON d.id = o.aggregate_id
                WHERE d.document_type_id = '""" + type + "'"));
    }

    private static Set<UUID> selectionTypes(UUID shipment) throws SQLException {
        Set<UUID> found = new HashSet<>();
        try (Connection c = raw(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT document_type_id FROM edms.shipment_document_selections WHERE shipment_id = '" + shipment + "'")) {
            while (rs.next()) {
                found.add(rs.getObject(1, UUID.class));
            }
        }
        return found;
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
