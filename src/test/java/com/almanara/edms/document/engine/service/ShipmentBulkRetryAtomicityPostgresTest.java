package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;
import com.almanara.edms.support.V1ChainPostgres;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 S-07: atomicity and concurrency of the explicit bulk retry against a real PostgreSQL and a real transaction
 * manager (decisions S07-D1 to S07-D6).
 *
 * <p>
 * What is proven here (each by reading persisted state over a separate connection, never only a return value):
 * <ul>
 * <li>two bulk retries of one FAILED, unsynced, bulk-generated document: exactly one requeues it, the other reports
 * {@code IN_PROGRESS}, and the final snapshot is the winner's (each request resolves its own marked shipment tables);
 * the loser's tables are absent, attempts and outbox rows show one requeue, number and template version are kept;</li>
 * <li>a fault after the document UPDATE (snapshot and status in one statement) and before commit rolls both back, and a
 * later retry succeeds;</li>
 * <li>a FAILED synced document and a FAILED non-bulk document are requeued without a snapshot refresh.</li>
 * </ul>
 *
 * <p>
 * Design notes:
 * <ul>
 * <li><b>Deterministic race.</b> A raw transaction holds the shipment row; both requests are started; the test waits
 * (bounded polling of {@code pg_stat_activity}, not a fixed sleep) until both backends wait on the shipment lock, then
 * releases it. The order in which the two then proceed is decided by PostgreSQL, so the assertions hold for either
 * winner. Bulk against bulk is serialized by the shipment row, so the loser takes the ordinary {@code PROCESSING}
 * branch; the optimistic {@code LOST_RACE} branch is not forced (decisions S07-D3).</li>
 * <li><b>Fault injection.</b> {@code replaceBulkSnapshot} only calls {@code save}; {@code requeueForGeneration} then
 * calls {@code saveAndFlush}, so the UPDATE carrying the new snapshot and the new status has run when the outbox row
 * is written. A test trigger on {@code outbox_messages} (SQLSTATE 40001, the S-05 pattern) refuses that row for a
 * document whose type code starts with {@value #FAULT_PREFIX}. A second trigger bumps a sequence, which PostgreSQL does
 * not roll back, when a FAILED-to-PROCESSING UPDATE of such a document runs; the test asserts the sequence moved, so
 * the rollback of an already executed write is shown, not assumed. The fault trigger is a deferred constraint trigger,
 * so it fires at the COMMIT (the retry body flushes before it reports REQUEUED, DEC-08b-5): the fault surfaces at the
 * commit and is reported {@code COMMIT_OUTCOME_UNCERTAIN}, retryable (pinned, S-02b).</li>
 * <li>Chain: Flyway applies {@code classpath:db/migration} up to V32 in a loopback-bound disposable container
 * ({@link V1ChainPostgres}, checked after start). The only DDL added is the two test triggers and the sequence. Mocked: file storage, the
 * data fetcher, the data-access guard, signatures, the engine, RabbitMQ, the saved-selection service. The
 * orchestrator, executor, document and numbering services, runner, outbox publisher and repositories are real.</li>
 * <li>Not covered: HTTP layer, method security, the consumer, {@code LOST_RACE} on PostgreSQL, retry-all (RA-03),
 * SQLSTATE {@code 40P01} end to end. The races are finite runs.</li>
 * </ul>
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentBulkRetryAtomicityPostgresTest {

    private static final String USER = "tester";
    static final String FAULT_PREFIX = "S07FAULT";
    private static final String LOCK_TIMEOUT = "60s";
    private static final int RACE_ITERATIONS = 3;
    private static final long WAIT_SECONDS = 30;

    /** The mark of the shipment tables this thread's last request resolved (the tables differ per request). */
    private static final ThreadLocal<String> MARK = new ThreadLocal<>();

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    private static AnnotationConfigApplicationContext ctx;
    private static ExecutorService pool;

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
            return fetcher;
        }

        /**
         * The real resolver, except that the shipment tables of a request are fixed to a fresh, marked row, so the
         * snapshot a request composes tells which request wrote it.
         */
        @Bean
        DocumentDataResolver documentDataResolver(DocumentSelectionRepository selectionRepository,
                ShipmentRepository shipmentRepository, DataFetcherService dataFetcherService,
                com.almanara.edms.company.CompanyRepository companyRepository) {
            DocumentDataResolver resolver = spy(
                    new DocumentDataResolver(selectionRepository, shipmentRepository, dataFetcherService, companyRepository));
            doAnswer(invocation -> {
                String mark = "mark-" + UUID.randomUUID();
                MARK.set(mark);
                return List.of(new TableData("shipments", List.of(Map.of("id", mark))));
            }).when(resolver).resolveShipmentTables(any());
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
        pool = Executors.newCachedThreadPool();
        ctx = new AnnotationConfigApplicationContext();
        // V1-V32 on a loopback-bound disposable container (decisions 18, R9-Q2/R9-Q3 option c)
        List<String> properties = new ArrayList<>(V1ChainPostgres.properties(POSTGRES));
        properties.addAll(List.of(
                "spring.datasource.hikari.connection-init-sql=SET lock_timeout = '" + LOCK_TIMEOUT + "'",
                "spring.datasource.hikari.maximum-pool-size=10",
                "app.outbox.confirm-timeout-ms=50"));
        TestPropertyValues.of(properties.toArray(String[]::new)).applyTo(ctx);
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
        V1ChainPostgres.assertAtTarget(ctx.getBean(DataSource.class));
        installTriggers();
    }

    @AfterAll
    static void stop() {
        pool.shutdownNow();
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

    // ------------------------------------------------------------------ concurrent bulk retries

    @Test
    void concurrentBulkRetriesRequeueTheDocumentOnceAndTheLoserLeavesTheWinnersSnapshot() throws Exception {
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            Fx fx = seedType();
            UUID document = failedDocument(shipment, fx);
            assertEligibleForRefresh(document);
            String snapshotBefore = snapshotOf(document);
            String number = numberOf(document);
            String template = templateVersionOf(document);
            assertThat(snapshotBefore).as("the bulk create froze a snapshot").isNotEmpty();
            assertThat(outboxForDocument(document)).as("the create row").isEqualTo(1);

            List<Settled> settled = raceHeldOnShipmentLock(shipment, 2, () -> retry(shipment, fx.type));

            List<Marked> results = new ArrayList<>();
            for (Settled s : settled) {
                assertThat(s.error).as("a bulk request never throws").isNull();
                results.add((Marked) s.value);
            }
            List<Marked> requeued = results.stream().filter(m -> m.item().outcome() == BulkItemOutcome.REQUEUED)
                    .toList();
            List<Marked> inProgress = results.stream().filter(m -> m.item().outcome() == BulkItemOutcome.IN_PROGRESS)
                    .toList();
            assertThat(requeued).as("exactly one request requeued the document").hasSize(1);
            assertThat(inProgress).as("the other reported IN_PROGRESS").hasSize(1);
            Marked winner = requeued.get(0);
            Marked loser = inProgress.get(0);
            assertThat(winner.mark()).isNotEqualTo(loser.mark());
            assertThat(winner.item().documentId()).isEqualTo(document);
            assertThat(loser.item().documentId()).isEqualTo(document);
            assertThat(winner.item().refreshed()).as("the winner refreshed the snapshot").isTrue();
            assertThat(loser.item().refreshed()).as("the loser refreshed nothing").isFalse();

            String snapshotAfter = snapshotOf(document);
            assertThat(snapshotAfter).as("the winner's refresh differs from the original snapshot")
                    .isNotEqualTo(snapshotBefore);
            assertThat(snapshotAfter).as("the committed snapshot is the winner's").contains(winner.mark());
            assertThat(snapshotAfter).as("the loser did not overwrite it").doesNotContain(loser.mark());
            assertThat(attempts(document)).as("one new attempt").isEqualTo(2);
            assertThat(status(document)).isEqualTo("PROCESSING");
            assertThat(outboxForDocument(document)).as("the create row and one requeue row").isEqualTo(2);
            assertThat(numberOf(document)).isEqualTo(number);
            assertThat(templateVersionOf(document)).isEqualTo(template);
            assertThat(docs(fx.type)).as("no second document").isEqualTo(1);
            assertThat(counter(fx)).as("a retry takes no number").isEqualTo(1);
        }
    }

    // ------------------------------------------------------------------ atomicity

    @Test
    void aFaultAfterTheSnapshotAndStatusUpdateRollsBackBothAndALaterRetrySucceeds() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();
        UUID document = failedDocument(shipment, fx);
        assertEligibleForRefresh(document);
        String snapshotBefore = snapshotOf(document);
        String number = numberOf(document);
        String template = templateVersionOf(document);
        long versionBefore = versionOf(document);
        assertThat(outboxForDocument(document)).isEqualTo(1);
        long witnessBefore = requeueWitness();

        setFault(fx, true);
        Marked faulted;
        try {
            faulted = retry(shipment, fx.type);
        } finally {
            setFault(fx, false);
        }

        ShipmentBulkItemResult item = faulted.item();
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(item.retryable()).isTrue();
        // the deferred trigger fires at the COMMIT: an UNCERTAIN commit, re-read
        assertThat(item.reason()).isEqualTo("COMMIT_OUTCOME_UNCERTAIN");
        assertThat(requeueWitness()).as("the UPDATE carrying the snapshot and the new status did run before the fault")
                .isGreaterThan(witnessBefore);
        assertThat(status(document)).as("the status change was rolled back").isEqualTo("FAILED");
        assertThat(attempts(document)).as("the attempt was rolled back").isEqualTo(1);
        assertThat(snapshotOf(document)).as("the snapshot refresh was rolled back").isEqualTo(snapshotBefore);
        assertThat(versionOf(document)).as("the row is as it was").isEqualTo(versionBefore);
        assertThat(outboxForDocument(document)).as("no requeue row").isEqualTo(1);
        assertThat(numberOf(document)).isEqualTo(number);
        assertThat(templateVersionOf(document)).isEqualTo(template);

        Marked again = retry(shipment, fx.type);
        assertThat(again.item().outcome()).as("the document stayed retryable").isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(again.item().refreshed()).isTrue();
        assertThat(snapshotOf(document)).isNotEqualTo(snapshotBefore).contains(again.mark());
        assertThat(attempts(document)).isEqualTo(2);
        assertThat(status(document)).isEqualTo("PROCESSING");
        assertThat(outboxForDocument(document)).isEqualTo(2);
    }

    // ------------------------------------------------------------------ runtime values on the refresh path

    @Test
    void aRefreshingRetryReplacesTheSnapshotAndKeepsTheStoredRuntimeValues() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();
        UUID document = failedDocument(shipment, fx);
        update("UPDATE edms.generated_documents SET runtime_values = ? WHERE id = ?",
                "{\"currency\":\"USD\",\"remark\":\"kept\"}", document);
        assertEligibleForRefresh(document);
        String runtimeBefore = runtimeValuesJsonOf(document);
        String snapshotBefore = snapshotOf(document);
        String number = numberOf(document);
        String template = templateVersionOf(document);
        assertThat(runtimeBefore).as("fixture: non-empty stored runtime values")
                .contains("currency").contains("USD").contains("remark").contains("kept");

        Marked retried = retry(shipment, fx.type);

        assertThat(retried.item().outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(retried.item().refreshed()).as("the explicit retry refreshed the snapshot").isTrue();
        assertThat(snapshotOf(document)).as("the snapshot was replaced").isNotEqualTo(snapshotBefore)
                .contains(retried.mark());
        assertThat(runtimeValuesJsonOf(document)).as("the stored runtime values are unchanged")
                .isEqualTo(runtimeBefore);
        assertThat(numberOf(document)).isEqualTo(number);
        assertThat(templateVersionOf(document)).isEqualTo(template);
        assertThat(attempts(document)).isEqualTo(2);
        assertThat(status(document)).isEqualTo("PROCESSING");
    }

    @Test
    void aFailedDocumentIsRetriedAfterItsNumberingWasDeactivatedAndItsTemplateUnpublished() throws Exception {
        // AC5, second clause, on PostgreSQL: readiness gates creation only; a retry keeps the number and template
        UUID shipment = seedShipment();
        Fx fx = seedType();
        UUID document = failedDocument(shipment, fx);
        String number = numberOf(document);
        String template = templateVersionOf(document);
        long counterBefore = counter(fx);
        update("UPDATE edms.numbering_configurations SET is_active = false WHERE id = ?", fx.numbering);
        update("UPDATE edms.template_versions SET status = 'DRAFT' WHERE template_id IN"
                + " (SELECT id FROM edms.templates WHERE document_type_id = ?)", fx.type);

        ShipmentBulkItemResult fresh = generate(seedShipment(), fx.type).items().get(0);
        assertThat(fresh.outcome()).as("a new document of the type cannot be created now")
                .isEqualTo(BulkItemOutcome.REJECTED);

        ShipmentBulkItemResult retried = generate(shipment, fx.type).items().get(0);

        assertThat(retried.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(retried.documentId()).isEqualTo(document);
        assertThat(status(document)).isEqualTo("PROCESSING");
        assertThat(attempts(document)).isEqualTo(2);
        assertThat(numberOf(document)).isEqualTo(number);
        assertThat(templateVersionOf(document)).isEqualTo(template);
        assertThat(counter(fx)).as("no number is taken").isEqualTo(counterBefore);
        assertThat(outboxForDocument(document)).as("the create row and one requeue row").isEqualTo(2);
    }

    // ------------------------------------------------------------------ refresh eligibility

    @Test
    void aFailedSyncedDocumentIsRequeuedWithoutASnapshotRefresh() throws Exception {
        assertRequeuedWithoutRefresh("synced = true");
    }

    @Test
    void aFailedDocumentThatIsNotBulkGeneratedIsRequeuedWithoutASnapshotRefresh() throws Exception {
        assertRequeuedWithoutRefresh("bulk_generated = false");
    }

    private static void assertRequeuedWithoutRefresh(String flip) throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();
        UUID document = failedDocument(shipment, fx);
        update("UPDATE edms.generated_documents SET " + flip + " WHERE id = ?", document);
        String snapshotBefore = snapshotOf(document);
        String number = numberOf(document);
        String template = templateVersionOf(document);
        String runtimeValues = runtimeValuesOf(document);

        MARK.remove();
        ShipmentBulkItemResult item = generate(shipment, fx.type).items().get(0);
        String mark = MARK.get();

        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(item.documentId()).isEqualTo(document);
        assertThat(item.refreshed()).as("no refresh is reported").isFalse();
        assertThat(snapshotOf(document)).as("the snapshot is untouched").isEqualTo(snapshotBefore);
        if (mark != null) {
            assertThat(snapshotOf(document)).doesNotContain(mark);
        }
        assertThat(attempts(document)).isEqualTo(2);
        assertThat(status(document)).isEqualTo("PROCESSING");
        assertThat(outboxForDocument(document)).as("the create row and one requeue row").isEqualTo(2);
        assertThat(numberOf(document)).isEqualTo(number);
        assertThat(templateVersionOf(document)).isEqualTo(template);
        assertThat(runtimeValuesOf(document)).isEqualTo(runtimeValues);
    }

    // ------------------------------------------------------------------ calls and synchronization

    private record Marked(ShipmentBulkItemResult item, String mark) {
    }

    /** One bulk retry of the type's FAILED document; the mark of the shipment tables this request resolved. */
    private static Marked retry(UUID shipment, UUID type) {
        MARK.remove();
        ShipmentBulkItemResult item = generate(shipment, type).items().get(0);
        String mark = MARK.get();
        assertThat(mark).as("the request resolved its own shipment tables").isNotNull();
        return new Marked(item, mark);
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

    /**
     * Starts {@code n} copies of {@code body} while a raw transaction holds the shipment row, waits until all of them
     * wait on that lock, releases it, and returns how each finished. The holder is released and the futures are
     * cancelled even when the wait fails.
     */
    private static <T> List<Settled> raceHeldOnShipmentLock(UUID shipment, int n, Callable<T> body) throws Exception {
        List<Future<T>> futures = new ArrayList<>();
        try (Connection holder = holdShipment(shipment)) {
            try {
                for (int i = 0; i < n; i++) {
                    futures.add(async(body));
                }
                awaitShipmentLockWaiters(n);
            } finally {
                holder.rollback();
            }
        } catch (Exception | Error e) {
            futures.forEach(f -> f.cancel(true));
            throw e;
        }
        List<Settled> settled = new ArrayList<>();
        for (Future<T> f : futures) {
            settled.add(settle(f));
        }
        return settled;
    }

    /** A transaction that holds the shipment row, as any writer of the shipment does until it commits. */
    private static Connection holdShipment(UUID shipment) throws SQLException {
        Connection c = raw();
        c.setAutoCommit(false);
        try (PreparedStatement ps = c.prepareStatement("SELECT id FROM edms.shipments WHERE id = ? FOR UPDATE")) {
            ps.setObject(1, shipment);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
            }
        } catch (SQLException | RuntimeException | Error e) {
            c.close();
            throw e;
        }
        return c;
    }

    /** Bounded observation of the server (not a fixed sleep): waits until {@code expected} backends wait on a shipment lock. */
    private static void awaitShipmentLockWaiters(int expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            int waiting = Integer.parseInt(one("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock'
                      AND query ILIKE '%shipments%' AND query ILIKE '%for%update%'"""));
            if (waiting >= expected) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("HARNESS: " + expected + " requests were not seen waiting on the shipment lock within "
                + WAIT_SECONDS + " s");
    }

    private static <T> Future<T> async(Callable<T> body) {
        return pool.submit(() -> {
            SecurityContextHolder.getContext()
                    .setAuthentication(new UsernamePasswordAuthenticationToken(USER, null, List.of()));
            try {
                return body.call();
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    private record Settled(Object value, Throwable error) {
    }

    private static Settled settle(Future<?> f) throws InterruptedException {
        try {
            return new Settled(f.get(90, TimeUnit.SECONDS), null);
        } catch (ExecutionException e) {
            return new Settled(null, e.getCause());
        } catch (TimeoutException e) {
            f.cancel(true);
            throw new AssertionError("HARNESS: an application call did not finish within 90 s", e);
        }
    }

    // ------------------------------------------------------------------ fixtures and probes

    private record Fx(UUID type, String code, UUID numbering) {
    }

    private static void assertEligibleForRefresh(UUID document) throws SQLException {
        assertThat(one("SELECT bulk_generated FROM edms.generated_documents WHERE id = '" + document + "'"))
                .as("fixture: bulk generated").isEqualTo("t");
        assertThat(one("SELECT synced FROM edms.generated_documents WHERE id = '" + document + "'"))
                .as("fixture: unsynced").isEqualTo("f");
        assertThat(status(document)).as("fixture: failed").isEqualTo("FAILED");
    }

    private static UUID seedShipment() throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'S07')", customer,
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
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'S07')", type, code);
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
        return new Fx(type, code, numbering);
    }

    /**
     * The test triggers, created in the disposable container: the fault on {@code outbox_messages} (the S-05 pattern)
     * and the witness that records, outside the transaction, that a FAILED-to-PROCESSING UPDATE of a marked document ran.
     */
    private static void installTriggers() throws SQLException {
        try (Connection c = raw(); Statement st = c.createStatement()) {
            st.execute("""
                    CREATE FUNCTION edms.s07_outbox_fault() RETURNS trigger AS $$
                    BEGIN
                        IF EXISTS (SELECT 1 FROM edms.generated_documents d
                                   JOIN edms.document_types t ON t.id = d.document_type_id
                                   WHERE d.id = NEW.aggregate_id AND t.code LIKE 'S07FAULT%') THEN
                            RAISE EXCEPTION 'S07 injected fault' USING ERRCODE = '40001';
                        END IF;
                        RETURN NEW;
                    END
                    $$ LANGUAGE plpgsql""");
            st.execute("""
                    CREATE CONSTRAINT TRIGGER s07_outbox_fault AFTER INSERT OR UPDATE ON edms.outbox_messages
                    DEFERRABLE INITIALLY DEFERRED
                    FOR EACH ROW EXECUTE FUNCTION edms.s07_outbox_fault()""");
            st.execute("CREATE SEQUENCE edms.s07_requeue_witness_seq");
            st.execute("""
                    CREATE FUNCTION edms.s07_requeue_witness() RETURNS trigger AS $$
                    BEGIN
                        IF OLD.status = 'FAILED' AND NEW.status = 'PROCESSING'
                           AND EXISTS (SELECT 1 FROM edms.document_types t
                                       WHERE t.id = NEW.document_type_id AND t.code LIKE 'S07FAULT%') THEN
                            PERFORM nextval('edms.s07_requeue_witness_seq');
                        END IF;
                        RETURN NEW;
                    END
                    $$ LANGUAGE plpgsql""");
            st.execute("""
                    CREATE TRIGGER s07_requeue_witness AFTER UPDATE ON edms.generated_documents
                    FOR EACH ROW EXECUTE FUNCTION edms.s07_requeue_witness()""");
        }
    }

    /** Turns the fault on for a type by giving it a marked code, or off by restoring its code. */
    private static void setFault(Fx fx, boolean on) throws SQLException {
        String code = on ? FAULT_PREFIX + fx.type.toString().substring(0, 8).toUpperCase() : fx.code;
        update("UPDATE edms.document_types SET code = ? WHERE id = ?", code, fx.type);
    }

    private static long requeueWitness() throws SQLException {
        return Long.parseLong(one("SELECT CASE WHEN is_called THEN last_value ELSE 0 END FROM edms.s07_requeue_witness_seq"));
    }

    private static String snapshotOf(UUID document) throws SQLException {
        return one("SELECT coalesce(data_snapshot::text, '') FROM edms.generated_documents WHERE id = '" + document + "'");
    }

    private static String templateVersionOf(UUID document) throws SQLException {
        return one("SELECT coalesce(template_version_id::text, '') FROM edms.generated_documents WHERE id = '" + document
                + "'");
    }

    private static String runtimeValuesOf(UUID document) throws SQLException {
        return one("SELECT coalesce(runtime_values::text, '') FROM edms.generated_documents WHERE id = '" + document
                + "'");
    }

    /** The stored runtime values as normalized JSON text, so the comparison is about content, not formatting. */
    private static String runtimeValuesJsonOf(UUID document) throws SQLException {
        return one("SELECT coalesce(runtime_values::jsonb::text, '') FROM edms.generated_documents WHERE id = '"
                + document + "'");
    }

    private static String numberOf(UUID document) throws SQLException {
        return one("SELECT document_number FROM edms.generated_documents WHERE id = '" + document + "'");
    }

    private static long versionOf(UUID document) throws SQLException {
        return Long.parseLong(one("SELECT version FROM edms.generated_documents WHERE id = '" + document + "'"));
    }

    private static int attempts(UUID document) throws SQLException {
        return Integer.parseInt(one("SELECT generation_attempts FROM edms.generated_documents WHERE id = '" + document + "'"));
    }

    private static String status(UUID document) throws SQLException {
        return one("SELECT status FROM edms.generated_documents WHERE id = '" + document + "'");
    }

    private static int docs(UUID type) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + type + "'"));
    }

    private static long counter(Fx fx) throws SQLException {
        return Long.parseLong(
                one("SELECT current_sequence FROM edms.numbering_configurations WHERE id = '" + fx.numbering + "'"));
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

    private static void update(String sql, Object... params) throws SQLException {
        try (Connection c = raw()) {
            update(c, sql, params);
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
