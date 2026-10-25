package com.almanara.edms.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 T030.6 gate-first lock order: the real {@link BulkItemProtocol} with the real executor body, ledger and
 * runner (the wiring of {@code BulkItemProtocolApplicationPathPostgresTest}) against a disposable PostgreSQL 16
 * container with Flyway V1-V33. Raw holder connections make the worker wait first at the gate, then at the numbering
 * row; NOWAIT probes on independent connections show what the worker does not hold at each point. It proves the order
 * for the CREATE path only (the retry path has no numbering). A skipped class proves nothing.
 */
@Testcontainers(disabledWithoutDocker = true)
class BulkItemProtocolGateLockOrderPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            // the shipment lock statement is long: keep the whole text in pg_stat_activity.query
            .withCommand("postgres", "-c", "track_activity_query_size=16384");

    private static final List<TableData> TABLES = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));
    private static AnnotationConfigApplicationContext ctx;

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, GeneratedDocumentService.class,
            GeneratedDocumentMapperImpl.class, NumberingService.class, NumberingConfigurationMapperImpl.class,
            DocumentDataResolver.class, DocumentSelectionService.class, DocumentSelectionMapperImpl.class,
            ShipmentBulkItemExecutor.class, BulkTransactionRunner.class, BulkGenerationLedger.class,
            BulkItemProtocol.class, OutboxMessagePublisher.class, AuditLogService.class,
            ShipmentCustomValuesService.class })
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
    static void start() {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        ctx = new AnnotationConfigApplicationContext();
        TestPropertyValues.of("spring.datasource.url=" + url, "spring.datasource.username=" + POSTGRES.getUsername(),
                "spring.datasource.password=" + POSTGRES.getPassword(), "spring.flyway.schemas=edms",
                "spring.flyway.create-schemas=true", "spring.flyway.locations=classpath:db/migration",
                "spring.jpa.hibernate.ddl-auto=none", "spring.jpa.properties.hibernate.default_schema=edms",
                "app.outbox.confirm-timeout-ms=50").applyTo(ctx);
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                JdbcTemplateAutoConfiguration.class, JdbcClientAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
    }

    @AfterAll
    static void stop() {
        ctx.close();
    }

    @Test
    void theGateIsTakenBeforeTheNumberingAndShipmentLocksAndTheOutcomeAndEventAreWrittenLast() throws Exception {
        Seeded s = seedRequest();
        BulkGenerationLedger ledger = ctx.getBean(BulkGenerationLedger.class);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Connection h1 = null;
        Connection h2 = null;
        try {
            // H1 holds the request row FOR UPDATE: the worker's gate (FOR KEY SHARE) cannot be granted
            h1 = holder();
            long h1Pid = pid(h1);
            lock(h1, "bulk_generation_requests", s.requestId);

            Future<ItemResult> worker = pool.submit(() -> {
                SecurityContextHolder.getContext()
                        .setAuthentication(new UsernamePasswordAuthenticationToken("tester", null, List.of()));
                try {
                    return ctx.getBean(BulkItemProtocol.class).run(s.requestId, s.itemId, Duration.ofSeconds(60),
                            () -> ctx.getBean(ShipmentBulkItemExecutor.class).decideCreate(command(s.fx)));
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });

            // 1. blocked at the gate, by H1, on the request row
            long workerPid = awaitBlockedBy(h1Pid, worker);
            assertThat(activeQuery(workerPid)).as("statement the worker waits in")
                    .contains("bulk_generation_requests").containsIgnoringCase("for key share");
            // nothing else is held yet: these probes raise 55P03 if the worker had locked the row
            assertThat(nowait("numbering_configurations", s.fx.numbering)).as("numbering not yet locked").isNull();
            assertThat(nowait("shipments", s.fx.shipment)).as("shipment not yet locked").isNull();
            assertThat(worker.isDone()).isFalse();

            // H2 takes the numbering row only now: earlier, the probe above would fail on H2's own lock
            h2 = holder();
            long h2Pid = pid(h2);
            lock(h2, "numbering_configurations", s.fx.numbering);

            // 2. release the gate: the worker passes it and blocks on the numbering row, behind H2
            h1.rollback();
            long secondWaiter = awaitBlockedBy(h2Pid, worker);
            assertThat(secondWaiter).as("same backend, same transaction").isEqualTo(workerPid);
            assertThat(activeQuery(workerPid)).as("statement the worker waits in")
                    .containsIgnoringCase("numbering_configurations");
            assertThat(nowait("shipments", s.fx.shipment)).as("numbering is awaited before the shipment lock")
                    .isNull();
            assertThat(nowait("bulk_generation_requests", s.requestId)).as("the worker still holds the gate")
                    .isEqualTo("55P03");
            assertThat(ledger.findItemState(s.itemId)).contains("PENDING");
            assertThat(count("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + s.fx.type
                    + "'")).isZero();
            assertThat(worker.isDone()).isFalse();

            // 3. release numbering: the worker finishes and records the outcome and the event
            h2.rollback();
            ItemResult result = worker.get(60, TimeUnit.SECONDS);
            assertThat(result.status()).isEqualTo(Status.RECORDED);
            assertThat(result.classification()).isEqualTo(Classification.COMMITTED);
            var item = ledger.findItems(s.requestId).get(0);
            assertThat(item.state()).isEqualTo("QUEUED");
            assertThat(item.documentId()).isEqualTo(result.decision().document().getId());
            assertThat(ledger.findEvents(s.requestId).stream().filter(e -> "ITEM_OUTCOME".equals(e.kind()))
                    .map(e -> e.toState()).toList()).containsExactly("QUEUED");
            assertThat(count("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + s.fx.type
                    + "'")).isEqualTo(1);
            System.out.println("[T030.6-GATE-ORDER-EVIDENCE] worker pid " + workerPid
                    + " waited at the request gate (blocked by " + h1Pid + "), then at numbering (blocked by " + h2Pid
                    + "), then committed the outcome and the event");
        } finally {
            closeQuietly(h1);
            closeQuietly(h2);
            pool.shutdownNow();
        }
    }

    @Test
    void theShipmentLockIsHeldBeforeTheItemOutcomeIsWritten() throws Exception {
        Seeded s = seedRequest();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Connection h1 = null;
        Connection h3 = null;
        try {
            // H1 holds the shipment row, H3 the item row: the worker has to wait at each in turn
            h1 = holder();
            long h1Pid = pid(h1);
            lock(h1, "shipments", s.fx.shipment);
            h3 = holder();
            long h3Pid = pid(h3);
            lock(h3, "bulk_generation_items", s.itemId);

            Future<ItemResult> worker = pool.submit(() -> {
                SecurityContextHolder.getContext()
                        .setAuthentication(new UsernamePasswordAuthenticationToken("tester", null, List.of()));
                try {
                    return ctx.getBean(BulkItemProtocol.class).run(s.requestId, s.itemId, Duration.ofSeconds(60),
                            () -> ctx.getBean(ShipmentBulkItemExecutor.class).decideCreate(command(s.fx)));
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });

            // A. blocked at the shipment lock by H1, having already passed the gate and numbering
            long workerPid = awaitBlockedBy(h1Pid, worker);
            assertThat(activeQuery(workerPid)).as("statement the worker waits in").containsIgnoringCase("shipments")
                    .containsPattern("(?i)for (no key )?update").doesNotContain("bulk_generation_items");
            assertThat(nowait("bulk_generation_requests", s.requestId)).as("the worker holds the gate")
                    .isEqualTo("55P03");
            assertThat(nowait("numbering_configurations", s.fx.numbering)).as("the worker holds the numbering row")
                    .isEqualTo("55P03");
            assertThat(worker.isDone()).isFalse();

            // B. release the shipment: the worker takes it, runs the body and waits at the item write, behind H3
            h1.rollback();
            long secondWaiter = awaitBlockedBy(h3Pid, worker);
            assertThat(secondWaiter).as("same backend, same transaction").isEqualTo(workerPid);
            assertThat(activeQuery(workerPid)).as("statement the worker waits in")
                    .containsIgnoringCase("update bulk_generation_items");
            assertThat(nowait("shipments", s.fx.shipment)).as("the worker holds the shipment lock at the item write")
                    .isEqualTo("55P03");
            assertThat(nowait("numbering_configurations", s.fx.numbering)).as("numbering still held")
                    .isEqualTo("55P03");
            assertThat(worker.isDone()).isFalse();

            // C. release the item row: the outcome and the event are written and committed
            h3.rollback();
            ItemResult result = worker.get(60, TimeUnit.SECONDS);
            assertThat(result.status()).isEqualTo(Status.RECORDED);
            assertThat(result.classification()).isEqualTo(Classification.COMMITTED);
            BulkGenerationLedger ledger = ctx.getBean(BulkGenerationLedger.class);
            assertThat(ledger.findItems(s.requestId).get(0).state()).isEqualTo("QUEUED");
            assertThat(ledger.findEvents(s.requestId).stream().filter(e -> "ITEM_OUTCOME".equals(e.kind()))
                    .map(e -> e.toState()).toList()).containsExactly("QUEUED");
            assertThat(count("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + s.fx.type
                    + "'")).isEqualTo(1);
            System.out.println("[T030.6-GATE-ORDER-EVIDENCE] worker pid " + workerPid + " waited at the shipment lock ("
                    + h1Pid + "), then at the item write (" + h3Pid + ") while holding shipment, numbering and gate");
        } finally {
            closeQuietly(h1);
            closeQuietly(h3);
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------------ fixtures and probes

    private record Seeded(Fx fx, UUID requestId, UUID itemId) {
    }

    private record Fx(UUID shipment, UUID type, UUID numbering) {
    }

    private static CreateCommand command(Fx fx) {
        return new CreateCommand(fx.shipment, fx.type, "EXCEL", false, null, "tester", Map.of(), List.of(), TABLES);
    }

    private static Seeded seedRequest() throws SQLException {
        Fx fx = seedBusiness();
        UUID requestId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        BulkGenerationLedger ledger = ctx.getBean(BulkGenerationLedger.class);
        var outcome = ctx.getBean(BulkTransactionRunner.class).run(() -> {
            ledger.insertRequest(new NewRequest(requestId, fx.shipment, "SHP-GO", UUID.randomUUID(), "Tester"));
            ledger.insertItem(new NewItem(itemId, requestId, 1, fx.type, "T", "Type", "EXPLICIT", "CREATE", null));
            ledger.insertRequestAcceptedEvent(requestId);
            return null;
        });
        assertThat(outcome.classification()).isEqualTo(Classification.COMMITTED);
        return new Seeded(fx, requestId, itemId);
    }

    private static Fx seedBusiness() throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        UUID type = UUID.randomUUID();
        UUID numbering = UUID.randomUUID();
        UUID template = UUID.randomUUID();
        String code = "T" + type.toString().substring(0, 6).toUpperCase();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'GO')", customer,
                    "C" + customer.toString().substring(0, 8));
            update(c, "INSERT INTO edms.shipments (id, shipment_number, customer_id) VALUES (?, ?, ?)", shipment,
                    "S" + shipment.toString().substring(0, 8), customer);
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'GO')", type, code);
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
        return new Fx(shipment, type, numbering);
    }

    private static Connection holder() throws SQLException {
        Connection c = raw();
        c.setAutoCommit(false);
        return c;
    }

    private static void closeQuietly(Connection c) {
        if (c == null) {
            return;
        }
        try {
            if (!c.isClosed()) {
                c.rollback();
                c.close();
            }
        } catch (SQLException ignored) {
            // the container is disposable
        }
    }

    private static long pid(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT pg_backend_pid()"); ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void lock(Connection c, String table, UUID id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM edms." + table + " WHERE id = ? FOR UPDATE")) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as("row to lock exists in " + table).isTrue();
            }
        }
    }

    /** SQLSTATE if the row cannot be locked right now, null if it can (autocommit: the probe releases at once). */
    private static String nowait(String table, UUID id) throws SQLException {
        try (Connection p = raw(); PreparedStatement ps = p.prepareStatement(
                "SELECT 1 FROM edms." + table + " WHERE id = ? FOR UPDATE NOWAIT")) {
            ps.setObject(1, id);
            ps.execute();
            return null;
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** The pid of a backend waiting behind {@code holderPid}; bounded, fails if the worker ends first. */
    private static long awaitBlockedBy(long holderPid, Future<?> worker) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        try (Connection p = raw(); PreparedStatement ps = p.prepareStatement(
                "SELECT pid FROM pg_stat_activity WHERE ?::int = ANY(pg_blocking_pids(pid))")) {
            while (System.nanoTime() < deadline) {
                ps.setLong(1, holderPid);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return rs.getLong(1);
                    }
                }
                if (worker.isDone()) {
                    throw new AssertionError("HARNESS: the protocol finished before it was seen blocked by "
                            + holderPid);
                }
                LockSupport.parkNanos(2_000_000L);
            }
        }
        throw new AssertionError("HARNESS: nothing blocked by pid " + holderPid + " within 30 s");
    }

    private static String activeQuery(long pid) throws SQLException {
        try (Connection p = raw(); PreparedStatement ps = p.prepareStatement(
                "SELECT query FROM pg_stat_activity WHERE pid = ?")) {
            ps.setLong(1, pid);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    private static long count(String sql) throws SQLException {
        try (Connection c = raw(); PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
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
}
