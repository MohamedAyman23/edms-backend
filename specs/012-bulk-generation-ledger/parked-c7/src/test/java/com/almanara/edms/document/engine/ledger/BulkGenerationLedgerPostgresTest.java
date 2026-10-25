package com.almanara.edms.document.engine.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.exception.LockNotAvailableClassifier;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.GateResult;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.ItemRow;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.NewItem;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.NewRequest;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Body;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;

/**
 * Spec 011 T030.3: {@link BulkGenerationLedger} against the draft V33 migration on a disposable PostgreSQL 16
 * container. V33 is executed here only, in a throwaway schema {@code edms}; no Flyway, no application schema, no
 * persistent database. A skipped class proves nothing.
 */
@Testcontainers(disabledWithoutDocker = true)
class BulkGenerationLedgerPostgresTest {

    private static final Path V33 = Path.of("src/main/resources/db/migration/V33__create_bulk_generation_ledger.sql");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static DriverManagerDataSource dataSource;
    private static JdbcClient jdbc;
    private static BulkTransactionRunner runner;
    private static BulkGenerationLedger ledger;

    @BeforeAll
    static void applyV33ToTheDisposableContainer() throws Exception {
        try (Connection c = DriverManagerDataSource_connection(); Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA edms");
        }
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl() + "&currentSchema=edms",
                POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute(Files.readString(V33));
        }
        jdbc = JdbcClient.create(dataSource);
        runner = new BulkTransactionRunner(new DataSourceTransactionManager(dataSource));
        ledger = new BulkGenerationLedger(jdbc);
    }

    @AfterAll
    static void tearDown() {
        // the container is disposed by Testcontainers
    }

    private static Connection DriverManagerDataSource_connection() throws Exception {
        return new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .getConnection();
    }

    // ------------------------------------------------------------------ helpers

    private static <T> RunOutcome<T> inTransaction(Body<T> body) {
        return runner.run(body);
    }

    private static <T> T committed(Body<T> body) {
        RunOutcome<T> outcome = runner.run(body);
        assertThat(outcome.classification()).as("failure=%s", outcome.bodyFailure()).isEqualTo(Classification.COMMITTED);
        return outcome.result();
    }

    private static UUID newRequest(int itemCount) {
        UUID requestId = UUID.randomUUID();
        committed(() -> {
            ledger.insertRequest(new NewRequest(requestId, UUID.randomUUID(), "SHP-1", UUID.randomUUID(), "Tester"));
            for (int i = 1; i <= itemCount; i++) {
                ledger.insertItem(new NewItem(UUID.randomUUID(), requestId, i, UUID.randomUUID(), "T" + i,
                        "Type " + i, "EXPLICIT", "CREATE", null));
            }
            ledger.insertRequestAcceptedEvent(requestId);
            return null;
        });
        return requestId;
    }

    private static UUID itemId(UUID requestId, int position) {
        return ledger.findItems(requestId).get(position - 1).id();
    }

    private static Throwable rootCause(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    // ------------------------------------------------------------------ acceptance writes and fresh reads

    @Test
    void acceptanceRowsAreReadBackInRequestOrderWithTheirEvents() {
        UUID requestId = newRequest(3);

        var request = ledger.findRequest(requestId).orElseThrow();
        assertThat(request.status()).isEqualTo("OPEN");
        assertThat(request.finalizedAt()).isNull();
        assertThat(request.acceptedAt()).isNotNull();
        assertThat(request.requestedByName()).isEqualTo("Tester");

        List<ItemRow> items = ledger.findItems(requestId);
        assertThat(items).extracting(ItemRow::position).containsExactly(1, 2, 3);
        assertThat(items).allSatisfy(i -> {
            assertThat(i.state()).isEqualTo("PENDING");
            assertThat(i.resolvedAt()).isNull();
            assertThat(i.targetMode()).isEqualTo("CREATE");
            assertThat(i.targetDocumentId()).isNull();
        });

        assertThat(ledger.findEvents(requestId)).singleElement().satisfies(e -> {
            assertThat(e.kind()).isEqualTo("REQUEST_ACCEPTED");
            assertThat(e.toState()).isEqualTo("OPEN");
            assertThat(e.itemId()).isNull();
        });
        assertThat(ledger.findRequest(UUID.randomUUID())).isEmpty();
        assertThat(ledger.findItems(UUID.randomUUID())).isEmpty();
    }

    @Test
    void documentModeItemKeepsItsTargetDocument() {
        UUID requestId = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        committed(() -> {
            ledger.insertRequest(new NewRequest(requestId, UUID.randomUUID(), "SHP-2", UUID.randomUUID(), "Tester"));
            ledger.insertItem(new NewItem(UUID.randomUUID(), requestId, 1, UUID.randomUUID(), "T1", "Type", "DEFAULTS",
                    "DOCUMENT", target));
            return null;
        });
        assertThat(ledger.findItems(requestId)).singleElement().satisfies(i -> {
            assertThat(i.targetMode()).isEqualTo("DOCUMENT");
            assertThat(i.targetDocumentId()).isEqualTo(target);
        });
    }

    @Test
    void acceptanceIsAllOrNothingWhenALaterInsertFails() {
        UUID requestId = UUID.randomUUID();
        RunOutcome<Void> outcome = inTransaction(() -> {
            ledger.insertRequest(new NewRequest(requestId, UUID.randomUUID(), "SHP-3", UUID.randomUUID(), "Tester"));
            ledger.insertItem(new NewItem(UUID.randomUUID(), requestId, 51, UUID.randomUUID(), "T", "Type",
                    "EXPLICIT", "CREATE", null));
            return null;
        });
        assertThat(outcome.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(outcome.bodyFailure()).isNotNull();
        assertThat(ledger.findRequest(requestId)).isEmpty();
    }

    @Test
    void writesAndLocksRefuseToRunWithoutATransaction() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> ledger.insertRequest(new NewRequest(id, id, "S", id, "n")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ledger.insertItem(new NewItem(id, id, 1, id, "T", "n", "EXPLICIT", "CREATE", null)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ledger.insertRequestAcceptedEvent(id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ledger.insertItemOutcomeEvent(id, id, "QUEUED"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ledger.insertRequestFinalizedEvent(id, "CLOSED"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ledger.takeGate(id, Duration.ofSeconds(1))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ledger.markItemOutcome(id, "QUEUED", null, id, null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ledger.lockRequestForUpdate(id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ledger.resolvePendingToUnresolved(id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ledger.closeRequest(id, "CLOSED")).isInstanceOf(IllegalStateException.class);
        // reads need none
        assertThat(ledger.findRequest(id)).isEmpty();
        assertThat(ledger.findItemState(id)).isEmpty();
    }

    // ------------------------------------------------------------------ gate

    @Test
    void gateReportsOpenNotOpenAndNotFoundAndRestoresLockTimeout() {
        UUID open = newRequest(1);
        UUID closed = newRequest(1);
        committed(() -> {
            ledger.markItemOutcome(itemId(closed, 1), "REJECTED", "NO_TEMPLATE", null, null);
            assertThat(ledger.closeRequest(closed, "CLOSED")).isTrue();
            return null;
        });

        committed(() -> {
            String before = jdbc.sql("SELECT current_setting('lock_timeout')").query(String.class).single();
            assertThat(ledger.takeGate(open, Duration.ofMillis(1500))).isEqualTo(GateResult.OPEN);
            assertThat(jdbc.sql("SELECT current_setting('lock_timeout')").query(String.class).single())
                    .isEqualTo(before);
            assertThat(ledger.takeGate(closed, Duration.ofSeconds(1))).isEqualTo(GateResult.NOT_OPEN);
            assertThat(ledger.takeGate(UUID.randomUUID(), Duration.ofSeconds(1))).isEqualTo(GateResult.NOT_FOUND);
            return null;
        });
        // nothing leaked into the pooled-style session: a fresh transaction sees the server default
        committed(() -> {
            assertThat(jdbc.sql("SELECT current_setting('lock_timeout')").query(String.class).single()).isEqualTo("0");
            return null;
        });
    }

    @Test
    void gateWaitsOnlyForGateWaitWhenTheFinalizerHoldsTheRequest() throws Exception {
        UUID requestId = newRequest(1);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<RunOutcome<Void>> finalizer = pool.submit(() -> runner.run(() -> {
                ledger.lockRequestForUpdate(requestId);
                locked.countDown();
                assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
                return null;
            }));
            assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            RunOutcome<GateResult> worker = runner.run(() -> ledger.takeGate(requestId, Duration.ofMillis(400)));
            long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            assertThat(worker.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
            assertThat(LockNotAvailableClassifier.class).isNotNull();
            assertThat(rootCause(worker.bodyFailure())).hasMessageContaining("lock timeout");
            assertThat(waitedMs).isBetween(300L, 5000L);

            release.countDown();
            assertThat(finalizer.get(20, TimeUnit.SECONDS).classification()).isEqualTo(Classification.COMMITTED);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void twoWorkersHoldTheGateAtTheSameTime() throws Exception {
        UUID requestId = newRequest(1);
        CountDownLatch bothHold = new CountDownLatch(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<RunOutcome<GateResult>> a = pool.submit(() -> gateAndWait(requestId, bothHold));
            Future<RunOutcome<GateResult>> b = pool.submit(() -> gateAndWait(requestId, bothHold));
            assertThat(a.get(20, TimeUnit.SECONDS).result()).isEqualTo(GateResult.OPEN);
            assertThat(b.get(20, TimeUnit.SECONDS).result()).isEqualTo(GateResult.OPEN);
        } finally {
            pool.shutdownNow();
        }
    }

    private static RunOutcome<GateResult> gateAndWait(UUID requestId, CountDownLatch bothHold) {
        return runner.run(() -> {
            GateResult result = ledger.takeGate(requestId, Duration.ofSeconds(2));
            bothHold.countDown();
            // only passes when the other worker holds the gate too (FOR KEY SHARE does not conflict with itself)
            assertThat(bothHold.await(10, TimeUnit.SECONDS)).isTrue();
            return result;
        });
    }

    // ------------------------------------------------------------------ item outcome

    @Test
    void conditionalOutcomeUpdateMovesAPendingItemOnceAndReportsTheRowCount() {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId, 1);
        UUID documentId = UUID.randomUUID();

        assertThat(ledger.findItemState(itemId)).contains("PENDING");
        assertThat(committed(() -> ledger.markItemOutcome(itemId, "QUEUED", null, documentId, "DOC-001"))).isTrue();
        committed(() -> {
            ledger.insertItemOutcomeEvent(requestId, itemId, "QUEUED");
            return null;
        });

        ItemRow row = ledger.findItems(requestId).get(0);
        assertThat(row.state()).isEqualTo("QUEUED");
        assertThat(row.documentId()).isEqualTo(documentId);
        assertThat(row.documentNumber()).isEqualTo("DOC-001");
        assertThat(row.resolvedAt()).isNotNull();

        // a second, different outcome finds the item no longer PENDING: zero rows, nothing changed
        assertThat(committed(() -> ledger.markItemOutcome(itemId, "FAILED_TO_QUEUE", "UNEXPECTED_ERROR", null, null)))
                .isFalse();
        assertThat(ledger.findItems(requestId).get(0).state()).isEqualTo("QUEUED");
        assertThat(ledger.findItemState(itemId)).contains("QUEUED");
        assertThat(committed(() -> ledger.markItemOutcome(UUID.randomUUID(), "REJECTED", "X", null, null))).isFalse();
    }

    @Test
    void typedOutcomeWithoutADocumentIsAcceptedAndCarriesItsReason() {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId, 1);
        assertThat(committed(() -> ledger.markItemOutcome(itemId, "REJECTED", "NO_TEMPLATE", null, null))).isTrue();
        ItemRow row = ledger.findItems(requestId).get(0);
        assertThat(row.state()).isEqualTo("REJECTED");
        assertThat(row.reasonCode()).isEqualTo("NO_TEMPLATE");
        assertThat(row.documentId()).isNull();
    }

    @Test
    void stateConstraintsRefuseInvalidOutcomesAndNothingPartialRemains() {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId, 1);

        // QUEUED needs a document
        RunOutcome<Boolean> noDocument = inTransaction(() -> ledger.markItemOutcome(itemId, "QUEUED", null, null, null));
        assertThat(noDocument.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        // a document number needs a document
        RunOutcome<Boolean> numberOnly = inTransaction(
                () -> ledger.markItemOutcome(itemId, "REJECTED", "X", null, "DOC-9"));
        assertThat(numberOnly.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        // PENDING is not a terminal state
        RunOutcome<Boolean> pending = inTransaction(() -> ledger.markItemOutcome(itemId, "PENDING", null, null, null));
        assertThat(pending.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        // unknown state
        RunOutcome<Boolean> unknown = inTransaction(() -> ledger.markItemOutcome(itemId, "DONE", null, null, null));
        assertThat(unknown.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);

        assertThat(ledger.findItemState(itemId)).contains("PENDING");
    }

    @Test
    void aTerminalItemCannotBeRewrittenAndIdentityColumnsCannotChange() {
        UUID requestId = newRequest(1);
        UUID itemId = itemId(requestId, 1);
        committed(() -> ledger.markItemOutcome(itemId, "REJECTED", "NO_TEMPLATE", null, null));

        RunOutcome<Integer> rewrite = inTransaction(() -> jdbc.sql(
                "UPDATE bulk_generation_items SET state = 'QUEUED', document_id = gen_random_uuid() WHERE id = :id")
                .param("id", itemId).update());
        assertThat(rewrite.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(rootCause(rewrite.bodyFailure())).hasMessageContaining("terminal item");

        UUID otherRequest = newRequest(1);
        UUID pendingItem = itemId(otherRequest, 1);
        RunOutcome<Integer> identity = inTransaction(() -> jdbc.sql(
                "UPDATE bulk_generation_items SET type_code = 'ZZ' WHERE id = :id").param("id", pendingItem).update());
        assertThat(identity.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(rootCause(identity.bodyFailure())).hasMessageContaining("never change");
    }

    // ------------------------------------------------------------------ events

    @Test
    void eventsAreOrderedByLedgerSequenceAndEachItemHasOneOutcomeEvent() {
        UUID requestId = newRequest(2);
        UUID first = itemId(requestId, 1);
        UUID second = itemId(requestId, 2);
        committed(() -> {
            ledger.markItemOutcome(second, "REJECTED", "NO_TEMPLATE", null, null);
            ledger.insertItemOutcomeEvent(requestId, second, "REJECTED");
            ledger.markItemOutcome(first, "ALREADY_EXISTS", null, UUID.randomUUID(), null);
            ledger.insertItemOutcomeEvent(requestId, first, "ALREADY_EXISTS");
            return null;
        });

        var events = ledger.findEvents(requestId);
        assertThat(events).extracting(e -> e.kind() + ":" + e.toState())
                .containsExactly("REQUEST_ACCEPTED:OPEN", "ITEM_OUTCOME:REJECTED", "ITEM_OUTCOME:ALREADY_EXISTS");
        assertThat(events).extracting(e -> e.itemId()).containsExactly(null, second, first);
        assertThat(events).extracting(e -> e.seq()).isSorted();

        RunOutcome<Void> duplicate = inTransaction(() -> {
            ledger.insertItemOutcomeEvent(requestId, first, "ALREADY_EXISTS");
            return null;
        });
        assertThat(duplicate.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);

        RunOutcome<Void> secondAcceptance = inTransaction(() -> {
            ledger.insertRequestAcceptedEvent(requestId);
            return null;
        });
        assertThat(secondAcceptance.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(ledger.findEvents(requestId)).hasSize(3);
    }

    @Test
    void anItemEventNeedsAnExistingItemOfTheSameRequestAndAValidState() {
        UUID requestId = newRequest(1);
        UUID otherRequest = newRequest(1);
        UUID foreignItem = itemId(otherRequest, 1);

        RunOutcome<Void> foreign = inTransaction(() -> {
            ledger.insertItemOutcomeEvent(requestId, foreignItem, "REJECTED");
            return null;
        });
        assertThat(foreign.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);

        RunOutcome<Void> badState = inTransaction(() -> {
            ledger.insertItemOutcomeEvent(requestId, itemId(requestId, 1), "PENDING");
            return null;
        });
        assertThat(badState.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);

        RunOutcome<Void> rewrite = inTransaction(() -> {
            jdbc.sql("UPDATE bulk_generation_events SET to_state = 'CLOSED' WHERE request_id = :id")
                    .param("id", requestId).update();
            return null;
        });
        assertThat(rewrite.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(rootCause(rewrite.bodyFailure())).hasMessageContaining("not allowed");
    }

    // ------------------------------------------------------------------ finalizer statements

    @Test
    void finalizerResolvesPendingItemsThenClosesWithTheDerivedStatus() {
        UUID requestId = newRequest(3);
        UUID done = itemId(requestId, 1);
        UUID stuckA = itemId(requestId, 2);
        UUID stuckB = itemId(requestId, 3);
        committed(() -> {
            ledger.markItemOutcome(done, "QUEUED", null, UUID.randomUUID(), "DOC-1");
            ledger.insertItemOutcomeEvent(requestId, done, "QUEUED");
            return null;
        });

        List<UUID> resolved = committed(() -> {
            assertThat(ledger.lockRequestForUpdate(requestId)).contains("OPEN");
            List<UUID> ids = ledger.resolvePendingToUnresolved(requestId);
            for (UUID id : ids) {
                ledger.insertItemOutcomeEvent(requestId, id, "UNRESOLVED");
            }
            ledger.insertRequestFinalizedEvent(requestId, "CLOSED_WITH_UNRESOLVED");
            assertThat(ledger.closeRequest(requestId, "CLOSED_WITH_UNRESOLVED")).isTrue();
            return ids;
        });

        assertThat(resolved).containsExactly(stuckA, stuckB);
        assertThat(ledger.findItems(requestId)).extracting(ItemRow::state)
                .containsExactly("QUEUED", "UNRESOLVED", "UNRESOLVED");
        var request = ledger.findRequest(requestId).orElseThrow();
        assertThat(request.status()).isEqualTo("CLOSED_WITH_UNRESOLVED");
        assertThat(request.finalizedAt()).isNotNull();
        assertThat(ledger.findEvents(requestId)).extracting(e -> e.kind())
                .containsExactly("REQUEST_ACCEPTED", "ITEM_OUTCOME", "ITEM_OUTCOME", "ITEM_OUTCOME",
                        "REQUEST_FINALIZED");

        // already closed: the conditional close writes nothing, and nothing PENDING is left to resolve
        assertThat(committed(() -> ledger.closeRequest(requestId, "CLOSED"))).isFalse();
        assertThat(committed(() -> ledger.resolvePendingToUnresolved(requestId))).isEmpty();
    }

    @Test
    void closeIsRefusedWhileAnItemIsPendingOrWithAWrongStatusAndLeavesTheRequestOpen() {
        UUID requestId = newRequest(2);
        committed(() -> ledger.markItemOutcome(itemId(requestId, 1), "FAILED_TO_QUEUE", "UNEXPECTED_ERROR", null, null));

        RunOutcome<Boolean> pending = inTransaction(() -> ledger.closeRequest(requestId, "CLOSED_WITH_QUEUING_FAILURES"));
        assertThat(pending.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(rootCause(pending.bodyFailure())).hasMessageContaining("PENDING");

        committed(() -> ledger.markItemOutcome(itemId(requestId, 2), "REJECTED", "NO_TEMPLATE", null, null));
        RunOutcome<Boolean> wrong = inTransaction(() -> ledger.closeRequest(requestId, "CLOSED"));
        assertThat(wrong.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(rootCause(wrong.bodyFailure())).hasMessageContaining("does not match");

        assertThat(ledger.findRequest(requestId).orElseThrow().status()).isEqualTo("OPEN");
        assertThat(committed(() -> ledger.closeRequest(requestId, "CLOSED_WITH_QUEUING_FAILURES"))).isTrue();
    }

    @Test
    void finalizerLockWaitsForAWorkerHoldingTheGate() throws Exception {
        UUID requestId = newRequest(1);
        CountDownLatch gated = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<RunOutcome<GateResult>> worker = pool.submit(() -> runner.run(() -> {
                GateResult result = ledger.takeGate(requestId, Duration.ofSeconds(2));
                gated.countDown();
                assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
                return result;
            }));
            assertThat(gated.await(20, TimeUnit.SECONDS)).isTrue();

            Future<RunOutcome<String>> finalizer = pool.submit(() -> runner.run(() -> {
                jdbc.sql("SET LOCAL lock_timeout = '300ms'").update();
                return ledger.lockRequestForUpdate(requestId).orElse("none");
            }));
            RunOutcome<String> blocked = finalizer.get(20, TimeUnit.SECONDS);
            assertThat(blocked.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
            assertThat(rootCause(blocked.bodyFailure())).hasMessageContaining("lock timeout");

            release.countDown();
            assertThat(worker.get(20, TimeUnit.SECONDS).result()).isEqualTo(GateResult.OPEN);
            assertThat(committed(() -> ledger.lockRequestForUpdate(requestId).orElse("none"))).isEqualTo("OPEN");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
