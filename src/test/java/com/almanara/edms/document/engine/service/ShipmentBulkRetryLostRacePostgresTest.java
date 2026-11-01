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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionTemplate;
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
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;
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
import com.almanara.edms.shipment.dto.BulkOrigin;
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
 * Spec 011 S-07, finding R2 ({@code final-plan.md} section 4): a full-service bulk retry that loses the document's
 * optimistic lock must roll its item transaction back and report {@code IN_PROGRESS}, leaving the winner's committed
 * state untouched.
 *
 * <p>
 * Production path exercised: {@link ShipmentBulkGenerationService#generate} (cheap read, item loop) to
 * {@link BulkTransactionRunner} (REQUIRES_NEW) to {@link ShipmentBulkItemExecutor#decideRetry}: shipment row lock,
 * document re-read, snapshot refresh ({@code GeneratedDocumentService.replaceBulkSnapshot}, which only {@code save}s),
 * then {@code GeneratedDocumentService.requeueForGeneration}, whose {@code saveAndFlush} issues
 * {@code UPDATE ... WHERE id = ? AND version = ?}. That UPDATE matches no row once another transaction has committed a
 * new version; Hibernate raises the optimistic failure, the service turns it into a {@code ConflictException} that
 * keeps it as its cause (through the {@code @Transactional} proxy, which marks the joined transaction rollback-only),
 * the executor maps it to {@code LOST_RACE} with {@code mustRollBack}, the runner rolls back and the orchestrator
 * reports {@code IN_PROGRESS}.
 *
 * <p>
 * Determinism (no sleeps, no scheduling assumption):
 * <ol>
 * <li>The winner is the real {@code GeneratedDocumentService.requeueForGeneration}, run in a transaction that this test
 * keeps open after the call returned. Its {@code saveAndFlush} has executed, so it holds the document row lock with a
 * new, uncommitted version. The shipment row is not touched, so the retry's shipment lock is not blocked.</li>
 * <li>Only then is the bulk retry started. Under READ COMMITTED it still reads the document at the old version (the
 * winner's change is invisible), takes the shipment lock, composes the refresh and issues its UPDATE, which blocks on the
 * winner's row lock.</li>
 * <li>The test polls {@code pg_stat_activity} (bounded) until a backend waits on a lock in an
 * {@code UPDATE ... generated_documents} statement, i.e. the retry is parked at the exact statement that will lose.
 * Only then is the winner committed. PostgreSQL re-evaluates the blocked UPDATE against the committed row, finds the
 * version changed and updates zero rows. The ordering "winner commits before the loser's lock result is resolved" is
 * therefore forced by the database, not by timing.</li>
 * </ol>
 *
 * <p>
 * Rollback is shown from persisted state and from the runner, not from the returned outcome (a commit of unknown
 * result would also report {@code IN_PROGRESS}, because the re-read finds the winner's PROCESSING document): the
 * recording runner must report {@code CONFIRMED_ROLLBACK} with a rollback-only transaction and completion status
 * ROLLED_BACK; the loser's {@code SNAPSHOT_UPDATE} audit row, whose INSERT is flushed before the failing UPDATE, was
 * issued (a witness trigger bumps a sequence, which PostgreSQL does not roll back) yet is absent afterwards; and the
 * snapshot, status, attempts, version and outbox rows are exactly the winner's.
 *
 * <p>
 * Boundaries: V1 to V32 in a loopback-bound disposable container ({@link V1ChainPostgres}); mocked: file storage, the data fetcher, the
 * data-access guard, signatures, the engine, RabbitMQ, the saved-selection service. The winner is a service-level
 * requeue (the call the manual endpoint makes) without the controller and its outbox row; HTTP and method security are
 * not involved. One scenario, run once; not a statement about other interleavings.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentBulkRetryLostRacePostgresTest {

    private static final String USER = "tester";
    private static final String LOCK_TIMEOUT = "60s";
    private static final long WAIT_SECONDS = 30;

    /** The mark of the shipment tables this thread's last request resolved (the tables differ per request). */
    private static final ThreadLocal<String> MARK = new ThreadLocal<>();

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    private static AnnotationConfigApplicationContext ctx;
    private static ExecutorService pool;

    /** The real runner, recording what every item transaction was observed to do. */
    static class RecordingRunner extends BulkTransactionRunner {

        final List<RunOutcome<?>> outcomes = new CopyOnWriteArrayList<>();

        RecordingRunner(PlatformTransactionManager transactionManager) {
            super(transactionManager);
        }

        @Override
        public <T> RunOutcome<T> run(Body<T> body, Predicate<? super T> rollbackRequested) {
            RunOutcome<T> outcome = super.run(body, rollbackRequested);
            outcomes.add(outcome);
            return outcome;
        }
    }

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, GeneratedDocumentService.class,
            GeneratedDocumentMapperImpl.class, NumberingService.class, NumberingConfigurationMapperImpl.class,
            DocumentSelectionService.class, DocumentSelectionMapperImpl.class, DocumentTypeReadiness.class,
            ShipmentBulkItemExecutor.class, OutboxMessagePublisher.class, AuditLogService.class,
            ShipmentCustomValuesService.class, ShipmentBulkGenerationService.class })
    static class TestConfig {

        @Bean
        RecordingRunner bulkTransactionRunner(PlatformTransactionManager transactionManager) {
            return new RecordingRunner(transactionManager);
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

        /**
         * The real resolver, except that the shipment tables of a request are a fresh, marked row, so a refreshed
         * snapshot always differs from the one it replaces and tells which request wrote it.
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
        installAuditWitness();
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

    // ------------------------------------------------------------------ the scenario

    @Test
    void aBulkRetryThatLosesTheDocumentsOptimisticLockRollsBackReportsInProgressAndWritesNothing() throws Exception {
        long deadlocksBefore = deadlocks();
        UUID shipment = seedShipment();
        Fx fx = seedType();
        UUID document = failedDocument(shipment, fx);

        // the state both writers start from
        assertEligibleForRefresh(document);
        String snapshotBefore = snapshotOf(document);
        long versionBefore = versionOf(document);
        int outboxBefore = outboxForDocument(document);
        assertThat(snapshotBefore).as("the bulk create froze a snapshot").isNotEmpty();
        assertThat(attempts(document)).isEqualTo(1);
        assertThat(outboxBefore).as("the create row").isEqualTo(1);
        assertThat(auditRows(document, "SNAPSHOT_UPDATE")).isZero();
        assertThat(auditRows(document, "REQUEUE")).isZero();
        long witnessBefore = auditWitness();
        RecordingRunner runner = ctx.getBean(RecordingRunner.class);
        runner.outcomes.clear();

        // the winner: the real service requeue, kept open after its UPDATE has run (row lock held, version bumped)
        PlatformTransactionManager transactionManager = ctx.getBean(PlatformTransactionManager.class);
        CountDownLatch winnerWrote = new CountDownLatch(1);
        CountDownLatch commitWinner = new CountDownLatch(1);
        Future<Boolean> winner = async(() -> new TransactionTemplate(transactionManager).execute(status -> {
            ctx.getBean(GeneratedDocumentService.class).requeueForGeneration(document, "winner");
            winnerWrote.countDown();
            awaitLatch(commitWinner);
            return Boolean.TRUE;
        }));

        Future<Marked> loser = null;
        try {
            assertThat(winnerWrote.await(WAIT_SECONDS, TimeUnit.SECONDS))
                    .as("HARNESS: the winner did not reach its open transaction").isTrue();
            loser = async(() -> retry(shipment, fx.type));
            awaitRetryParkedOnTheDocumentUpdate();
        } catch (Exception | Error e) {
            winner.cancel(true);
            if (loser != null) {
                loser.cancel(true);
            }
            throw e;
        } finally {
            commitWinner.countDown();
        }

        Settled won = settle(winner);
        Settled lost = settle(loser);

        // no error escapes the service contract
        assertThat(won.error).as("the winner committed").isNull();
        assertThat(lost.error).as("a bulk request never throws").isNull();
        Marked retry = (Marked) lost.value;
        ShipmentBulkItemResult item = retry.item();
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(item.retryable()).isFalse();
        assertThat(item.documentId()).isEqualTo(document);
        assertThat(item.refreshed()).as("the loser refreshed nothing").isFalse();
        // the re-read after the confirmed rollback reports the winner's state, not the stale pre-lock entity
        assertThat(item.documentStatus()).as("the winner's status").isEqualTo("PROCESSING");
        assertThat(item.attempt()).as("the winner's attempt").isEqualTo(2);
        assertThat(item.origin()).isEqualTo(BulkOrigin.BULK);

        // the path taken: an optimistic loss decided in the body, rolled back and observed as rolled back
        assertThat(runner.outcomes).as("the loser's one item transaction").hasSize(1);
        RunOutcome<?> run = runner.outcomes.get(0);
        assertThat(run.classification()).as("a confirmed rollback, not an uncertain commit")
                .isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(run.bodyFailure()).as("the body returned a decision instead of throwing").isNull();
        assertThat(run.transactionFailure()).isNull();
        assertThat(run.rollbackOnlyObserved()).as("the @Transactional proxy marked the item transaction rollback-only")
                .isTrue();
        assertThat(run.completionStatus()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
        ItemDecision decision = (ItemDecision) run.result();
        assertThat(decision.outcome()).isEqualTo(ItemDecision.Outcome.LOST_RACE);
        assertThat(decision.mustRollBack()).isTrue();

        // persisted state: exactly the winner's
        assertThat(status(document)).as("the winner's status").isEqualTo("PROCESSING");
        assertThat(attempts(document)).as("the winner's one new attempt, none from the loser").isEqualTo(2);
        assertThat(versionOf(document)).as("one committed change (the winner's)").isEqualTo(versionBefore + 1);
        assertThat(snapshotOf(document)).as("the loser's refresh was not persisted").isEqualTo(snapshotBefore)
                .doesNotContain(retry.mark());
        assertThat(outboxForDocument(document)).as("the loser wrote no outbox row").isEqualTo(outboxBefore);
        assertThat(auditRows(document, "REQUEUE")).as("only the winner's audit row").isEqualTo(1);

        // the loser did write before it lost, and that write was rolled back
        assertThat(auditWitness()).as("the loser's SNAPSHOT_UPDATE audit INSERT reached the database")
                .isGreaterThan(witnessBefore);
        assertThat(auditRows(document, "SNAPSHOT_UPDATE")).as("and it is not persisted").isZero();

        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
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

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(90, TimeUnit.SECONDS)) {
                throw new IllegalStateException("HARNESS: the winner was never released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HARNESS: the winner was interrupted", e);
        }
    }

    /**
     * Bounded observation of the server (not a fixed sleep): waits until a backend waits on a lock inside an UPDATE of
     * {@code generated_documents}, i.e. the retry sits at the statement that the winner's row lock blocks.
     */
    private static void awaitRetryParkedOnTheDocumentUpdate() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            int waiting = Integer.parseInt(one("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock'
                      AND query ILIKE 'update%generated_documents%'"""));
            if (waiting >= 1) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("HARNESS: the retry was not seen waiting on the document UPDATE within "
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
     * A witness, created in the disposable container: every audit INSERT with action {@code SNAPSHOT_UPDATE} bumps a
     * sequence. PostgreSQL does not roll a sequence back, so it shows that the INSERT was issued even though the
     * transaction that issued it rolled back.
     */
    private static void installAuditWitness() throws SQLException {
        try (Connection c = raw(); Statement st = c.createStatement()) {
            st.execute("CREATE SEQUENCE edms.s07_lost_race_audit_witness_seq");
            st.execute("""
                    CREATE FUNCTION edms.s07_lost_race_audit_witness() RETURNS trigger AS $$
                    BEGIN
                        IF NEW.action = 'SNAPSHOT_UPDATE' THEN
                            PERFORM nextval('edms.s07_lost_race_audit_witness_seq');
                        END IF;
                        RETURN NEW;
                    END
                    $$ LANGUAGE plpgsql""");
            st.execute("""
                    CREATE TRIGGER s07_lost_race_audit_witness BEFORE INSERT ON edms.audit_logs
                    FOR EACH ROW EXECUTE FUNCTION edms.s07_lost_race_audit_witness()""");
        }
    }

    private static long auditWitness() throws SQLException {
        return Long.parseLong(
                one("SELECT CASE WHEN is_called THEN last_value ELSE 0 END FROM edms.s07_lost_race_audit_witness_seq"));
    }

    private static int auditRows(UUID document, String action) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.audit_logs WHERE entity_id = '" + document
                + "' AND action = '" + action + "'"));
    }

    private static long deadlocks() {
        String logs = POSTGRES.getLogs();
        int n = 0;
        for (int i = logs.indexOf("deadlock detected"); i >= 0; i = logs.indexOf("deadlock detected", i + 17)) {
            n++;
        }
        return n;
    }

    private static String snapshotOf(UUID document) throws SQLException {
        return one("SELECT coalesce(data_snapshot::text, '') FROM edms.generated_documents WHERE id = '" + document + "'");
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
