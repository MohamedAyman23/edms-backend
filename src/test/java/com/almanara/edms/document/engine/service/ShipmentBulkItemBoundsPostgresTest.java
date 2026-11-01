package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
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
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.generated.GeneratedDocumentMapperImpl;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.numbering.NumberingConfigurationMapperImpl;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionMapperImpl;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;
import com.almanara.edms.support.V1ChainPostgres;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * S-16 (DEC-08b) and AUD-27 on PostgreSQL, with the real orchestrator, executor, runner, numbering, documents, outbox
 * publisher (its asynchronous fast path, as the application builds it) and repositories, on a Hikari pool of <b>one</b>
 * connection:
 * <ul>
 * <li>AUD-27: every item of a bulk request is queued and every outbox row becomes SENT through the fast path. Before
 * the fix the after-commit publish needed a second connection while the committing item still held the only one (M-01
 * S0: the row stayed PENDING and the request waited for the pool timeout).</li>
 * <li>Item {@code lock_timeout}: a lock held elsewhere longer than the bound fails the item with
 * {@code FAILED_TO_QUEUE}/{@code TRANSIENT_DATABASE_CONFLICT}, retryable, with nothing written (no document, no number,
 * no outbox row), for the shipment lock and the numbering counter lock of a create and the shipment lock of a retry.</li>
 * <li>Flush before a queued result (DEC-08b-5): an outbox INSERT refused by an immediate trigger (40001) fails inside
 * the body, so the item is a confirmed rollback ({@code TRANSIENT_DATABASE_CONFLICT}, retryable, nothing written), not
 * an uncertain commit.</li>
 * <li>Item {@code statement_timeout} (second context, 300 ms lock bound below a 600 ms statement bound; a test trigger
 * makes the document INSERT of a SLOW type sleep 2 s, so a statement, not a lock wait, exceeds the bound): {@code UNEXPECTED_ERROR},
 * not retryable, nothing written.</li>
 * <li>Both bounds are {@code SET LOCAL}: afterwards the pooled connection still has the session value set by
 * {@code connection-init-sql}, after a commit and after a rollback.</li>
 * </ul>
 * Locks are held from a separate raw JDBC connection (outside the pool). The only DDL added is the two test triggers.
 * Testcontainers only, loopback-bound, V1-V32.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentBulkItemBoundsPostgresTest {

    private static final String USER = "tester";
    /** The session value every pooled connection starts with; a leaked SET LOCAL value would replace it. */
    private static final String SESSION_LOCK_TIMEOUT = "7s";
    private static final String SESSION_STATEMENT_TIMEOUT = "8s";
    private static final String FAULT_PREFIX = "S16FAULT";
    private static final String SLOW_PREFIX = "S16SLOW";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    /** lock bound 400 ms, statement bound 15 s */
    private static AnnotationConfigApplicationContext lockBound;
    /** lock bound 300 ms, statement bound 600 ms */
    private static AnnotationConfigApplicationContext statementBound;

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, GeneratedDocumentService.class,
            GeneratedDocumentMapperImpl.class, NumberingService.class, NumberingConfigurationMapperImpl.class,
            DocumentSelectionService.class, DocumentSelectionMapperImpl.class, DocumentTypeReadiness.class,
            ShipmentBulkItemExecutor.class, BulkTransactionRunner.class, OutboxMessagePublisher.class,
            AuditLogService.class, ShipmentCustomValuesService.class, ShipmentBulkGenerationService.class,
            DataFetcherService.class, DocumentDataResolver.class })
    static class TestConfig {

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder().build();
        }

        /** A broker that confirms and routes every publish at once. */
        @Bean
        RabbitTemplate rabbitTemplate() {
            RabbitTemplate rabbit = mock(RabbitTemplate.class);
            doAnswer(inv -> {
                CorrelationData correlation = inv.getArgument(4);
                correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
                return null;
            }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                    any(CorrelationData.class));
            return rabbit;
        }

        @Bean
        FileStorageService fileStorageService() {
            return mock(FileStorageService.class);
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
        lockBound = context(400, 15_000);
        V1ChainPostgres.assertAtTarget(lockBound.getBean(DataSource.class));
        statementBound = context(300, 600);
        installTriggers();
    }

    private static AnnotationConfigApplicationContext context(int lockMs, int statementMs) {
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        List<String> properties = new ArrayList<>(V1ChainPostgres.properties(POSTGRES));
        properties.add("spring.datasource.hikari.maximum-pool-size=1");
        properties.add("spring.datasource.hikari.minimum-idle=1");
        properties.add("spring.datasource.hikari.connection-timeout=10000");
        properties.add("spring.datasource.hikari.connection-init-sql=SET lock_timeout = '" + SESSION_LOCK_TIMEOUT
                + "'; SET statement_timeout = '" + SESSION_STATEMENT_TIMEOUT + "'");
        properties.add("app.outbox.confirm-timeout-ms=2000");
        properties.add("app.bulk.item-lock-timeout-ms=" + lockMs);
        properties.add("app.bulk.item-statement-timeout-ms=" + statementMs);
        TestPropertyValues.of(properties.toArray(String[]::new)).applyTo(ctx);
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
        return ctx;
    }

    @AfterAll
    static void stop() {
        if (statementBound != null) {
            statementBound.close();
        }
        if (lockBound != null) {
            lockBound.close();
        }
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

    // ------------------------------------------------------------------ AUD-27

    @Test
    void onAPoolOfOneConnectionEveryItemIsQueuedAndTheFastPathSendsEveryOutboxRow() throws Exception {
        UUID shipment = seedShipment();
        List<UUID> types = List.of(seedReadyType(), seedReadyType(), seedReadyType());

        long started = System.nanoTime();
        ShipmentBulkGenerationResponse response = generate(lockBound, shipment, types);
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome).containsOnly(BulkItemOutcome.QUEUED);
        assertThat(response.items()).hasSize(3);
        // well below the 10 s pool timeout an item would wait for a second connection before the fix
        assertThat(elapsedMs).as("request duration ms").isLessThan(8_000);
        awaitAllOutboxRowsSent(shipment, 3);
        assertSessionBoundsRestored(lockBound);
    }

    // ------------------------------------------------------------------ lock_timeout

    @Test
    void aShipmentLockHeldLongerThanTheItemLockTimeoutFailsTheCreateRetryablyWithNothingWritten() throws Exception {
        UUID shipment = seedShipment();
        UUID type = seedReadyType();
        long sequenceBefore = currentSequence(type);

        ShipmentBulkItemResult item;
        long elapsedMs;
        try (Connection holder = holdLock("SELECT id FROM edms.shipments WHERE id = ? FOR UPDATE", shipment)) {
            long started = System.nanoTime();
            item = generate(lockBound, shipment, List.of(type)).items().get(0);
            elapsedMs = (System.nanoTime() - started) / 1_000_000;
            holder.rollback();
        }

        assertTransientNothingWritten(item, shipment, type, sequenceBefore);
        assertThat(elapsedMs).as("bounded by the 400 ms lock timeout, not the 7 s session value").isLessThan(5_000);
        assertSessionBoundsRestored(lockBound);
    }

    @Test
    void aNumberingCounterLockHeldLongerThanTheItemLockTimeoutFailsTheCreateRetryablyWithNothingWritten()
            throws Exception {
        UUID shipment = seedShipment();
        UUID type = seedReadyType();
        long sequenceBefore = currentSequence(type);

        ShipmentBulkItemResult item;
        long elapsedMs;
        try (Connection holder = holdLock(
                "SELECT id FROM edms.numbering_configurations WHERE document_type_id = ? FOR UPDATE", type)) {
            long started = System.nanoTime();
            item = generate(lockBound, shipment, List.of(type)).items().get(0);
            elapsedMs = (System.nanoTime() - started) / 1_000_000;
            holder.rollback();
        }

        assertTransientNothingWritten(item, shipment, type, sequenceBefore);
        assertThat(elapsedMs).as("bounded by the 400 ms lock timeout, not the 7 s session value").isLessThan(5_000);
        assertSessionBoundsRestored(lockBound);
    }

    @Test
    void aShipmentLockHeldLongerThanTheItemLockTimeoutFailsTheRetryRetryablyAndLeavesTheDocumentFailed()
            throws Exception {
        UUID shipment = seedShipment();
        UUID type = seedReadyType();
        ShipmentBulkItemResult created = generate(lockBound, shipment, List.of(type)).items().get(0);
        assertThat(created.outcome()).isEqualTo(BulkItemOutcome.QUEUED);
        UUID document = created.documentId();
        awaitAllOutboxRowsSent(shipment, 1);
        try (Connection c = raw()) {
            update(c, "UPDATE edms.generated_documents SET status = 'FAILED', generation_status = 'FAILED' WHERE id = ?",
                    document);
        }
        int attemptsBefore = attempts(document);

        ShipmentBulkItemResult item;
        long elapsedMs;
        try (Connection holder = holdLock("SELECT id FROM edms.shipments WHERE id = ? FOR UPDATE", shipment)) {
            long started = System.nanoTime();
            item = lockBound.getBean(ShipmentBulkGenerationService.class).retryFailed(shipment, null).items().get(0);
            elapsedMs = (System.nanoTime() - started) / 1_000_000;
            holder.rollback();
        }

        assertThat(elapsedMs).as("bounded by the 400 ms lock timeout, not the 7 s session value").isLessThan(5_000);
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(item.reason()).isEqualTo(ShipmentBulkGenerationService.REASON_TRANSIENT_CONFLICT);
        assertThat(item.retryable()).isTrue();
        assertThat(status(document)).isEqualTo("FAILED");
        assertThat(attempts(document)).isEqualTo(attemptsBefore);
        assertThat(outboxRows(shipment)).isEqualTo(1);
        assertSessionBoundsRestored(lockBound);
    }

    // ------------------------------------------------------------------ flush before a queued result

    @Test
    void anOutboxInsertRefusedInsideTheBodyIsAConfirmedRetryableRollbackNotAnUncertainCommit() throws Exception {
        UUID shipment = seedShipment();
        UUID before = seedReadyType("S16");
        UUID faulty = seedReadyType(FAULT_PREFIX);
        long sequenceBefore = currentSequence(faulty);

        List<ShipmentBulkItemResult> items = generate(lockBound, shipment, List.of(before, faulty)).items();

        assertThat(items.get(0).outcome()).isEqualTo(BulkItemOutcome.QUEUED);
        assertTransientNothingWritten(items.get(1), shipment, faulty, sequenceBefore, 1);
        assertSessionBoundsRestored(lockBound);
    }

    // ------------------------------------------------------------------ statement_timeout

    @Test
    void aStatementLongerThanTheItemStatementTimeoutFailsTheItemAsUnexpectedAndNotRetryableWithNothingWritten()
            throws Exception {
        UUID shipment = seedShipment();
        UUID type = seedReadyType(SLOW_PREFIX);
        long sequenceBefore = currentSequence(type);

        long started = System.nanoTime();
        ShipmentBulkItemResult item = generate(statementBound, shipment, List.of(type)).items().get(0);
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(elapsedMs).as("cancelled at the 600 ms statement bound, not after the 2 s sleep").isLessThan(1_900);

        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(item.reason()).isEqualTo(ShipmentBulkGenerationService.REASON_UNEXPECTED_ERROR);
        assertThat(item.retryable()).isFalse();
        assertThat(item.documentId()).isNull();
        assertThat(documents(shipment)).isZero();
        assertThat(currentSequence(type)).isEqualTo(sequenceBefore);
        assertThat(outboxRows(shipment)).isZero();
        assertSessionBoundsRestored(statementBound);
    }

    // ------------------------------------------------------------------ assertions

    private static void assertTransientNothingWritten(ShipmentBulkItemResult item, UUID shipment, UUID type,
            long sequenceBefore) throws SQLException {
        assertTransientNothingWritten(item, shipment, type, sequenceBefore, 0);
    }

    /** {@code othersCommitted}: documents (each with one outbox row) other items of the request committed. */
    private static void assertTransientNothingWritten(ShipmentBulkItemResult item, UUID shipment, UUID type,
            long sequenceBefore, int othersCommitted) throws SQLException {
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(item.reason()).isEqualTo(ShipmentBulkGenerationService.REASON_TRANSIENT_CONFLICT);
        assertThat(item.retryable()).isTrue();
        assertThat(item.documentId()).isNull();
        assertThat(documents(shipment)).isEqualTo(othersCommitted);
        assertThat(currentSequence(type)).as("the number taken in the rolled-back item is not kept")
                .isEqualTo(sequenceBefore);
        assertThat(outboxRows(shipment)).isEqualTo(othersCommitted);
    }

    /** The only pooled connection still carries the connection-init-sql values: no SET LOCAL value leaked. */
    private static void assertSessionBoundsRestored(AnnotationConfigApplicationContext ctx) throws SQLException {
        try (Connection c = ctx.getBean(DataSource.class).getConnection(); Statement s = c.createStatement()) {
            assertThat(show(s, "lock_timeout")).isEqualTo(SESSION_LOCK_TIMEOUT);
            assertThat(show(s, "statement_timeout")).isEqualTo(SESSION_STATEMENT_TIMEOUT);
        }
    }

    private static String show(Statement s, String setting) throws SQLException {
        try (ResultSet rs = s.executeQuery("SHOW " + setting)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static void awaitAllOutboxRowsSent(UUID shipment, int expected) throws Exception {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (true) {
            int sent = count("""
                    SELECT count(*) FROM edms.outbox_messages o JOIN edms.generated_documents d ON d.id = o.aggregate_id
                    WHERE d.shipment_id = ? AND o.status = 'SENT'""", shipment);
            if (sent == expected) {
                assertThat(outboxRows(shipment)).isEqualTo(expected);
                return;
            }
            assertThat(System.nanoTime()).as("outbox rows SENT: " + sent + " of " + expected).isLessThan(deadline);
            Thread.sleep(50);
        }
    }

    // ------------------------------------------------------------------ fixtures

    private static ShipmentBulkGenerationResponse generate(AnnotationConfigApplicationContext ctx, UUID shipment,
            List<UUID> types) {
        List<ShipmentBulkItemRequest> items = types.stream()
                .map(t -> new ShipmentBulkItemRequest(t, null, null, null, null, null)).toList();
        return ctx.getBean(ShipmentBulkGenerationService.class).generate(shipment,
                new ShipmentBulkGenerationRequest(items));
    }

    /** Takes a row lock on a raw connection and keeps the transaction open until the caller ends it. */
    private static Connection holdLock(String sql, UUID id) throws SQLException {
        Connection c = raw();
        c.setAutoCommit(false);
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as("the row to lock exists").isTrue();
            }
        }
        return c;
    }

    private static int documents(UUID shipment) throws SQLException {
        return count("SELECT count(*) FROM edms.generated_documents WHERE shipment_id = ?", shipment);
    }

    private static int outboxRows(UUID shipment) throws SQLException {
        return count("""
                SELECT count(*) FROM edms.outbox_messages o JOIN edms.generated_documents d ON d.id = o.aggregate_id
                WHERE d.shipment_id = ?""", shipment);
    }

    private static long currentSequence(UUID type) throws SQLException {
        return count("SELECT current_sequence FROM edms.numbering_configurations WHERE document_type_id = ?", type);
    }

    private static int attempts(UUID document) throws SQLException {
        return count("SELECT generation_attempts FROM edms.generated_documents WHERE id = ?", document);
    }

    private static String status(UUID document) throws SQLException {
        try (Connection c = raw(); PreparedStatement ps = c.prepareStatement(
                "SELECT status FROM edms.generated_documents WHERE id = ?")) {
            ps.setObject(1, document);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    private static int count(String sql, UUID id) throws SQLException {
        try (Connection c = raw(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    /** A shipment with the references the resolver reads. */
    private static UUID seedShipment() throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID loading = UUID.randomUUID();
        UUID discharge = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'S16')", customer,
                    "C" + customer.toString().substring(0, 8));
            update(c, "INSERT INTO edms.ports (id, name, unlocode, port_type) VALUES (?, 'S16 load', ?, 'SEA')", loading,
                    "L" + loading.toString().substring(0, 8));
            update(c, "INSERT INTO edms.ports (id, name, unlocode, port_type) VALUES (?, 'S16 disch', ?, 'SEA')",
                    discharge, "D" + discharge.toString().substring(0, 8));
            update(c, """
                    INSERT INTO edms.shipments (id, shipment_number, customer_id, port_of_loading_id, port_of_discharge_id)
                    VALUES (?, ?, ?, ?, ?)""", shipment, "S" + shipment.toString().substring(0, 8), customer, loading,
                    discharge);
        }
        return shipment;
    }

    private static UUID seedReadyType() throws SQLException {
        return seedReadyType("S16");
    }

    /** An active, ready type whose code starts with {@code prefix}: numbering, a template and a published version. */
    private static UUID seedReadyType(String prefix) throws SQLException {
        UUID type = UUID.randomUUID();
        String code = prefix + type.toString().substring(0, 8).toUpperCase();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'S16')", type, code);
            update(c, """
                    INSERT INTO edms.numbering_configurations
                        (id, document_type_id, prefix, sequence_start, current_sequence, padding, reset_policy)
                    VALUES (?, ?, ?, 1, 0, 6, 'NEVER')""", UUID.randomUUID(), type, code.substring(0, 10));
            UUID template = UUID.randomUUID();
            update(c, "INSERT INTO edms.templates (id, document_type_id, name, format) VALUES (?, ?, 'T', 'EXCEL')",
                    template, type);
            update(c, """
                    INSERT INTO edms.template_versions (id, template_id, version_number, status, source_type)
                    VALUES (?, ?, 1, 'PUBLISHED', 'UPLOADED_EXCEL')""", UUID.randomUUID(), template);
        }
        return type;
    }

    /**
     * The test triggers, created in the disposable container: an outbox row for a document of a FAULT type is refused
     * at once (40001), and the INSERT of a document of a SLOW type sleeps 2 s.
     */
    private static void installTriggers() throws SQLException {
        try (Connection c = raw(); Statement st = c.createStatement()) {
            st.execute("""
                    CREATE FUNCTION edms.s16_outbox_fault() RETURNS trigger AS $$
                    BEGIN
                        IF EXISTS (SELECT 1 FROM edms.generated_documents d
                                   JOIN edms.document_types t ON t.id = d.document_type_id
                                   WHERE d.id = NEW.aggregate_id AND t.code LIKE '%s%%') THEN
                            RAISE EXCEPTION 'S16 injected fault' USING ERRCODE = '40001';
                        END IF;
                        RETURN NEW;
                    END
                    $$ LANGUAGE plpgsql""".formatted(FAULT_PREFIX));
            st.execute("""
                    CREATE TRIGGER s16_outbox_fault BEFORE INSERT OR UPDATE ON edms.outbox_messages
                    FOR EACH ROW EXECUTE FUNCTION edms.s16_outbox_fault()""");
            st.execute("""
                    CREATE FUNCTION edms.s16_slow_document() RETURNS trigger AS $$
                    BEGIN
                        IF EXISTS (SELECT 1 FROM edms.document_types t
                                   WHERE t.id = NEW.document_type_id AND t.code LIKE '%s%%') THEN
                            PERFORM pg_sleep(2);
                        END IF;
                        RETURN NEW;
                    END
                    $$ LANGUAGE plpgsql""".formatted(SLOW_PREFIX));
            st.execute("""
                    CREATE TRIGGER s16_slow_document BEFORE INSERT ON edms.generated_documents
                    FOR EACH ROW EXECUTE FUNCTION edms.s16_slow_document()""");
        }
    }

    private static Connection raw() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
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
