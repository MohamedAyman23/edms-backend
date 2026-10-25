package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.document.engine.ledger.BulkGenerationLedger;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.NewItem;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.NewRequest;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.service.BulkItemProtocol.ItemResult;
import com.almanara.edms.document.engine.service.BulkItemProtocol.Status;
import com.almanara.edms.document.engine.service.ItemDecision.Outcome;
import com.almanara.edms.document.generated.entity.GeneratedDocument;

/**
 * Spec 011 T030.6: {@link BulkItemProtocol} with the real {@link BulkTransactionRunner} and ledger against the draft
 * V33 migration on a disposable PostgreSQL 16 container (a throwaway schema {@code edms}; no Flyway, no persistent
 * database). Covers G1, G2, G3, G7, ORC-1 and the ledger half of ORC-4. The business side is a test-owned table; the
 * executor and the numbering/shipment locks are out of scope here. A skipped class proves nothing.
 */
@Testcontainers(disabledWithoutDocker = true)
class BulkItemProtocolPostgresTest {

    private static final Path V33 = Path.of("src/main/resources/db/migration/V33__create_bulk_generation_ledger.sql");
    private static final Duration WAIT = Duration.ofSeconds(2);

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static DriverManagerDataSource dataSource;
    private static JdbcClient jdbc;
    private static BulkTransactionRunner runner;
    private static BulkGenerationLedger ledger;
    private static BulkItemProtocol protocol;

    @BeforeAll
    static void applyV33ToTheDisposableContainer() throws Exception {
        try (Connection c = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword()).getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA edms");
        }
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl() + "&currentSchema=edms",
                POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute(Files.readString(V33));
            s.execute("CREATE TABLE probe_business (id UUID PRIMARY KEY)");
        }
        jdbc = JdbcClient.create(dataSource);
        runner = new BulkTransactionRunner(new DataSourceTransactionManager(dataSource));
        ledger = new BulkGenerationLedger(jdbc);
        protocol = new BulkItemProtocol(runner, ledger);
    }

    // ------------------------------------------------------------------ helpers

    private static UUID newRequest(int itemCount) {
        UUID requestId = UUID.randomUUID();
        var outcome = runner.run(() -> {
            ledger.insertRequest(new NewRequest(requestId, UUID.randomUUID(), "SHP-1", UUID.randomUUID(), "Tester"));
            for (int i = 1; i <= itemCount; i++) {
                ledger.insertItem(new NewItem(UUID.randomUUID(), requestId, i, UUID.randomUUID(), "T" + i,
                        "Type " + i, "EXPLICIT", "CREATE", null));
            }
            ledger.insertRequestAcceptedEvent(requestId);
            return null;
        });
        assertThat(outcome.classification()).isEqualTo(Classification.COMMITTED);
        return requestId;
    }

    private static UUID itemId(UUID requestId) {
        return ledger.findItems(requestId).get(0).id();
    }

    private static String state(UUID itemId) {
        return ledger.findItemState(itemId).orElseThrow();
    }

    private static long itemEvents(UUID requestId) {
        return ledger.findEvents(requestId).stream().filter(e -> "ITEM_OUTCOME".equals(e.kind())).count();
    }

    private static long probeRows() {
        return jdbc.sql("SELECT count(*) FROM probe_business").query(Long.class).single();
    }

    private static void insertProbe() {
        jdbc.sql("INSERT INTO probe_business (id) VALUES (:id)").param("id", UUID.randomUUID()).update();
    }

    private static ItemDecision rejectedLedgerOnly() {
        return ItemDecision.rejected("NO_TEMPLATE", false);
    }

    private static ItemDecision queuedWithEffects() {
        insertProbe();
        // QUEUED must carry a document (V33 constraint)
        GeneratedDocument document = mock(GeneratedDocument.class);
        when(document.getId()).thenReturn(UUID.randomUUID());
        when(document.getDocumentNumber()).thenReturn("DOC-1");
        return new ItemDecision(Outcome.QUEUED, null, document, false, true);
    }

    // ------------------------------------------------------------------ ORC-1 / success

    @Test
    void orc1_aTypedOutcomeFoundBeforeAnyEffectCommitsWithOnlyTheLedgerWrite() {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId);
        long probesBefore = probeRows();

        ItemResult result = protocol.run(requestId, itemId, WAIT, () -> rejectedLedgerOnly());

        assertThat(result.status()).isEqualTo(Status.RECORDED);
        assertThat(result.ledgerOnly()).isTrue();
        assertThat(state(itemId)).isEqualTo("REJECTED");
        assertThat(ledger.findItems(requestId).get(0).reasonCode()).isEqualTo("NO_TEMPLATE");
        assertThat(itemEvents(requestId)).isEqualTo(1);
        assertThat(probeRows()).as("every request-specific delta other than the ledger is zero").isEqualTo(probesBefore);
    }

    @Test
    void theOutcomeEventAndTheEffectsCommitTogether() {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId);
        long probesBefore = probeRows();

        ItemResult result = protocol.run(requestId, itemId, WAIT, () -> queuedWithEffects());

        assertThat(result.status()).isEqualTo(Status.RECORDED);
        assertThat(state(itemId)).isEqualTo("QUEUED");
        assertThat(itemEvents(requestId)).isEqualTo(1);
        assertThat(probeRows()).isEqualTo(probesBefore + 1);
    }

    @Test
    void aRollbackOnlyTransactionNeverCommitsTheLedgerOutcomeAndRecordsNothingYet() {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId);
        long probesBefore = probeRows();

        ItemResult result = protocol.run(requestId, itemId, WAIT, () -> {
            // a participating collaborator that threw leaves the shared transaction rollback-only: reproduce it
            ConnectionHolder holder = (ConnectionHolder) TransactionSynchronizationManager.getResource(dataSource);
            holder.setRollbackOnly();
            return rejectedLedgerOnly();
        });

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(result.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(result.rollbackConfirmed()).isTrue();
        assertThat(state(itemId)).isEqualTo("PENDING");
        assertThat(itemEvents(requestId)).isZero();
        assertThat(probeRows()).isEqualTo(probesBefore);
    }

    // ------------------------------------------------------------------ G1 / G2 / G3 / G7

    @Test
    void g1_aWorkerWaitingBehindTheFinalizerWritesNothingAndFindsTheRequestClosed() throws Exception {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId);
        CountDownLatch locked = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> finalizer = pool.submit(() -> runner.run(() -> {
                ledger.lockRequestForUpdate(requestId);
                locked.countDown();
                Thread.sleep(600); // the worker's gate statement is waiting meanwhile
                List<UUID> resolved = ledger.resolvePendingToUnresolved(requestId);
                for (UUID id : resolved) {
                    ledger.insertItemOutcomeEvent(requestId, id, "UNRESOLVED");
                }
                ledger.insertRequestFinalizedEvent(requestId, "CLOSED_WITH_UNRESOLVED");
                return ledger.closeRequest(requestId, "CLOSED_WITH_UNRESOLVED");
            }));
            assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();

            AtomicReference<Boolean> bodyRan = new AtomicReference<>(false);
            ItemResult result = protocol.run(requestId, itemId, Duration.ofSeconds(10), () -> {
                bodyRan.set(true);
                return queuedWithEffects();
            });
            finalizer.get(20, TimeUnit.SECONDS);

            assertThat(result.status()).isEqualTo(Status.GATE_CLOSED);
            assertThat(bodyRan.get()).isFalse();
            assertThat(state(itemId)).as("only the finalizer wrote").isEqualTo("UNRESOLVED");
            assertThat(itemEvents(requestId)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void g1_aGateThatTimesOutBehindTheFinalizerWritesNothing() throws Exception {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(1);
        try {
            Future<?> finalizer = pool.submit(() -> runner.run(() -> {
                ledger.lockRequestForUpdate(requestId);
                locked.countDown();
                release.await(20, TimeUnit.SECONDS);
                return null;
            }));
            assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();

            ItemResult result = protocol.run(requestId, itemId, Duration.ofMillis(300),
                    () -> queuedWithEffects());
            release.countDown();
            finalizer.get(20, TimeUnit.SECONDS);

            assertThat(result.status()).isEqualTo(Status.GATE_UNAVAILABLE);
            assertThat(state(itemId)).isEqualTo("PENDING");
            assertThat(itemEvents(requestId)).isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void g2_theFinalizerWaitsForAnInFlightWorkerAndThenResolvesOnlyWhatIsStillPending() throws Exception {
        UUID requestId = newRequest(2);
        UUID first = ledger.findItems(requestId).get(0).id();
        UUID second = ledger.findItems(requestId).get(1).id();
        CountDownLatch inBody = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ItemResult> worker = pool.submit(() -> protocol.run(requestId, first, WAIT, () -> {
                inBody.countDown();
                finish.await(20, TimeUnit.SECONDS);
                return queuedWithEffects();
            }));
            assertThat(inBody.await(20, TimeUnit.SECONDS)).isTrue();

            Future<List<UUID>> finalizer = pool.submit(() -> runner.run(() -> {
                ledger.lockRequestForUpdate(requestId); // waits for the worker's FOR KEY SHARE
                return ledger.resolvePendingToUnresolved(requestId);
            }).result());
            Thread.sleep(500);
            assertThat(finalizer.isDone()).as("the finalizer is blocked by the in-flight worker").isFalse();

            finish.countDown();
            assertThat(worker.get(20, TimeUnit.SECONDS).status()).isEqualTo(Status.RECORDED);
            assertThat(finalizer.get(20, TimeUnit.SECONDS)).containsExactly(second);
            assertThat(state(first)).isEqualTo("QUEUED");
            assertThat(state(second)).isEqualTo("UNRESOLVED");
        } finally {
            finish.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void g3_anItemAlreadyFinishedIsNotOverwrittenAndTheBodyNeverRuns() {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId);
        runner.run(() -> ledger.markItemOutcome(itemId, "ALREADY_EXISTS", null, null, null));
        long probesBefore = probeRows();

        ItemResult result = protocol.run(requestId, itemId, WAIT, () -> queuedWithEffects());

        assertThat(result.status()).isEqualTo(Status.ITEM_NOT_PENDING);
        assertThat(state(itemId)).isEqualTo("ALREADY_EXISTS");
        assertThat(probeRows()).isEqualTo(probesBefore);
    }

    @Test
    void g3_aStaleWorkerWhoseItemWasResolvedMeanwhileRollsBackItsEffectsAndAppendsNoEvent() throws Exception {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId);
        long probesBefore = probeRows();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            ItemResult result = protocol.run(requestId, itemId, WAIT, () -> {
                // another writer finishes the item after this worker's recheck and before its conditional update
                pool.submit(() -> runner.run(() -> ledger.markItemOutcome(itemId, "UNRESOLVED", null, null, null)))
                        .get(20, TimeUnit.SECONDS);
                return queuedWithEffects();
            });

            assertThat(result.status()).isEqualTo(Status.ITEM_NOT_PENDING);
            assertThat(result.rollbackConfirmed()).isTrue();
            assertThat(state(itemId)).isEqualTo("UNRESOLVED");
            assertThat(itemEvents(requestId)).isZero();
            assertThat(probeRows()).as("the stale worker's effects are gone").isEqualTo(probesBefore);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void g7_theItemTransactionRunsAtReadCommitted() {
        UUID requestId = newRequest(1);
        AtomicReference<String> isolation = new AtomicReference<>();

        protocol.run(requestId, itemId(requestId), WAIT, () -> {
            isolation.set(jdbc.sql("SHOW transaction_isolation").query(String.class).single());
            return rejectedLedgerOnly();
        });

        assertThat(isolation.get()).isEqualTo("read committed");
    }

    @Test
    void g7_atRepeatableReadTheGateAfterAFinalizerCommitFailsWithASerializationErrorInsteadOfNoRow()
            throws Exception {
        UUID requestId = newRequest(1);
        try (Connection worker = dataSource.getConnection()) {
            worker.setAutoCommit(false);
            worker.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement s = worker.createStatement()) {
                s.execute("SELECT status FROM bulk_generation_requests WHERE id = '" + requestId + "'"); // snapshot
            }
            runner.run(() -> {
                ledger.lockRequestForUpdate(requestId);
                List<UUID> resolved = ledger.resolvePendingToUnresolved(requestId);
                for (UUID id : resolved) {
                    ledger.insertItemOutcomeEvent(requestId, id, "UNRESOLVED");
                }
                ledger.insertRequestFinalizedEvent(requestId, "CLOSED_WITH_UNRESOLVED");
                return ledger.closeRequest(requestId, "CLOSED_WITH_UNRESOLVED");
            });

            String sqlState = null;
            try (PreparedStatement ps = worker.prepareStatement(
                    "SELECT status FROM bulk_generation_requests WHERE id = ? FOR KEY SHARE")) {
                ps.setObject(1, requestId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                }
            } catch (SQLException e) {
                sqlState = e.getSQLState();
            } finally {
                worker.rollback();
            }
            assertThat(sqlState).as("the failure mode the READ COMMITTED contract excludes").isEqualTo("40001");
        }
    }

    // ------------------------------------------------------------------ ORC-4, ledger half

    @Test
    void orc4_aCommitThatRaisesIsUnknownAndNothingIsReportedRecorded() {
        BulkItemProtocol failing = protocolWith(new FaultyManager(false, true, false));
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId);

        ItemResult result = failing.run(requestId, itemId, WAIT, () -> rejectedLedgerOnly());

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(result.itemState()).isNull();
        assertThat(result.classification()).isEqualTo(Classification.UNCERTAIN);
        assertThat(result.rollbackConfirmed()).isFalse();
        assertThat(state(itemId)).as("the ledger is left PENDING for passive finalization").isEqualTo("PENDING");
        assertThat(itemEvents(requestId)).isZero();
    }

    @Test
    void orc4_aCommitThatRaisedAfterTheDatabaseCommittedIsStillNeitherSuccessNorRollback() {
        BulkItemProtocol failing = protocolWith(new FaultyManager(true, false, false));
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId);

        ItemResult result = failing.run(requestId, itemId, WAIT, () -> rejectedLedgerOnly());

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(result.rollbackConfirmed()).isFalse();
        assertThat(state(itemId)).as("the database did commit; the response still says UNKNOWN").isEqualTo("REJECTED");
    }

    @Test
    void orc4_aRollbackThatRaisesIsUnknownNotConfirmed() {
        BulkItemProtocol failing = protocolWith(new FaultyManager(false, false, true));
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId);

        ItemResult result = failing.run(requestId, itemId, WAIT, () -> {
            throw new IllegalStateException("body failed");
        });

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(result.rollbackConfirmed()).isFalse();
        assertThat(result.classification()).isEqualTo(Classification.UNCERTAIN);
        assertThat(itemEvents(requestId)).isZero();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    /**
     * Delegates to the real manager. {@code commitThenRaise}: the database commits, then the call raises;
     * {@code failCommit}: the commit is refused (connection released, nothing committed); {@code rollbackThenRaise}:
     * the database rolls back, then the call raises.
     */
    private static final class FaultyManager implements PlatformTransactionManager {

        private final DataSourceTransactionManager delegate = new DataSourceTransactionManager(dataSource);
        private final boolean commitThenRaise;
        private final boolean failCommit;
        private final boolean rollbackThenRaise;

        FaultyManager(boolean commitThenRaise, boolean failCommit, boolean rollbackThenRaise) {
            this.commitThenRaise = commitThenRaise;
            this.failCommit = failCommit;
            this.rollbackThenRaise = rollbackThenRaise;
        }

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) throws TransactionException {
            return delegate.getTransaction(definition);
        }

        @Override
        public void commit(TransactionStatus status) throws TransactionException {
            if (failCommit) {
                delegate.rollback(status);
                throw new TransactionSystemException("commit failed");
            }
            delegate.commit(status);
            if (commitThenRaise) {
                throw new TransactionSystemException("connection lost after commit");
            }
        }

        @Override
        public void rollback(TransactionStatus status) throws TransactionException {
            delegate.rollback(status);
            if (rollbackThenRaise) {
                throw new TransactionSystemException("rollback failed");
            }
        }
    }

    private static BulkItemProtocol protocolWith(PlatformTransactionManager manager) {
        return new BulkItemProtocol(new BulkTransactionRunner(manager), ledger);
    }
}
