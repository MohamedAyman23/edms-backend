package com.almanara.edms.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Spec 011 S1 evidence (E1): PostgreSQL lock semantics the proposed request gate relies on, on a test-owned scratch
 * schema. It tests PostgreSQL only. It cannot validate the eventual ledger migration (unique indexes, FK actions,
 * triggers): that is a separate, later conformance run. Nothing here touches application code or the real schema.
 * <p>
 * Failure vocabulary: an AssertionError starting with "HARNESS:" is a setup/barrier defect (evidence unavailable); any
 * other assertion failure with all preconditions green is a protocol contradiction. A skipped class proves nothing.
 */
@Testcontainers(disabledWithoutDocker = true)
class GateProtocolScratchPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCommand("postgres", "-c", "log_lock_waits=on");

    private static final String SCHEMA = "s1_scratch";
    private static final String GATE = "SELECT status FROM request WHERE id = ? AND status = 'OPEN' FOR KEY SHARE";
    private static final String ITEM_RESOLVE = "UPDATE item SET state = 'RESOLVED' WHERE id = ? AND state = 'PENDING'";
    private static final String EVENT = "INSERT INTO event (request_id, item_id, type) VALUES (?, ?, 'ITEM_RESOLVED')";

    private static final List<Connection> OPEN = new CopyOnWriteArrayList<>();
    private static ExecutorService pool;

    private record Fixture(UUID request, UUID item, UUID numbering, UUID shipment) {
    }

    @BeforeAll
    static void schema() throws Exception {
        pool = Executors.newCachedThreadPool();
        try (Connection c = raw(); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA " + SCHEMA);
            st.execute("SET search_path TO " + SCHEMA);
            st.execute("CREATE TABLE request (id uuid PRIMARY KEY, status text NOT NULL)");
            st.execute("CREATE TABLE request_u (id uuid PRIMARY KEY, status text NOT NULL, UNIQUE (id, status))");
            st.execute("CREATE TABLE item (id uuid PRIMARY KEY, request_id uuid NOT NULL REFERENCES request(id), "
                    + "state text NOT NULL)");
            st.execute("CREATE TABLE event (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), "
                    + "request_id uuid NOT NULL REFERENCES request(id), item_id uuid REFERENCES item(id), "
                    + "type text NOT NULL)");
            st.execute("CREATE TABLE effects (id serial PRIMARY KEY, note text NOT NULL)");
            st.execute("CREATE TABLE numbering (id uuid PRIMARY KEY, seq int NOT NULL)");
            st.execute("CREATE TABLE shipment_stub (id uuid PRIMARY KEY)");
        }
        try (Connection c = open(true)) {
            ev("server_version=" + one(c, "SHOW server_version") + " deadlock_timeout=" + one(c, "SHOW deadlock_timeout")
                    + " isolation=" + one(c, "SHOW transaction_isolation") + " lock_timeout=" + one(c, "SHOW lock_timeout"));
        }
    }

    @AfterAll
    static void cleanup() throws Exception {
        for (Connection c : OPEN) {
            try {
                if (!c.isClosed()) {
                    c.close();
                }
            } catch (SQLException ignored) {
                // closing rolls back whatever is open
            }
        }
        pool.shutdownNow();
        try (Connection c = raw(); Statement st = c.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            ev("leftover test sessions after cleanup=" + one(c, "SELECT count(*) FROM pg_stat_activity WHERE "
                    + "datname = current_database() AND pid <> pg_backend_pid() AND state <> 'idle'"));
        }
    }

    // ------------------------------------------------------------------ A: gate versus finalizer

    @Test
    void a1_gateFirst_finalizerWaitsThenSeesTheCommittedEffects() throws Exception {
        Fixture f = fixture();
        try (Connection w = open(false); Connection r = open(false)) {
            baseline("A1", w);
            long wPid = pid(w);
            long rPid = pid(r);
            assertThat(gate(w, f.request)).as("gate row").isEqualTo(1);
            Future<Integer> rf = pool.submit(() -> {
                rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request);
                return count(r, "SELECT count(*) FROM item WHERE request_id = ? AND state = 'RESOLVED'", f.request);
            });
            long waiter = awaitBlockedBy(wPid, rf);
            precondition(waiter == rPid, "the blocked backend is the finalizer");
            assertThat(rf.isDone()).as("CONTRADICTION: finalizer must wait for the gate holder").isFalse();
            update(w, "INSERT INTO effects(note) VALUES (?)", f.request.toString());
            assertThat(update(w, ITEM_RESOLVE, f.item)).isEqualTo(1);
            update(w, EVENT, f.request, f.item);
            w.commit();
            assertThat(rf.get(30, TimeUnit.SECONDS)).as("finalizer sees the committed item").isEqualTo(1);
            assertThat(update(r, "UPDATE request SET status = 'COMPLETED' WHERE id = ? AND status = 'OPEN'", f.request))
                    .isEqualTo(1);
            r.commit();
            ev("A1 waiter pid=" + waiter + " blockedBy=" + wPid + " ok");
        }
        assertThat(count(null, "SELECT count(*) FROM effects WHERE note = ?", f.request.toString())).isEqualTo(1);
    }

    @Test
    void a2_finalizerFirst_waitingWorkerSeesTerminalAndWritesNothing() throws Exception {
        Fixture f = fixture();
        try (Connection r = open(false); Connection w = open(false)) {
            baseline("A2", w);
            long rPid = pid(r);
            long wPid = pid(w);
            rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request);
            Future<Integer> wf = pool.submit(() -> gate(w, f.request));
            long waiter = awaitBlockedBy(rPid, wf);
            precondition(waiter == wPid, "the blocked backend is the worker");
            update(r, "UPDATE item SET state = 'UNRESOLVED' WHERE request_id = ? AND state = 'PENDING'", f.request);
            update(r, "UPDATE request SET status = 'COMPLETED_WITH_UNRESOLVED' WHERE id = ? AND status = 'OPEN'", f.request);
            r.commit();
            assertThat(wf.get(30, TimeUnit.SECONDS)).as("CONTRADICTION: gate after terminal commit must return no row")
                    .isZero();
            w.rollback();
            ev("A2 gate after terminal = 0 rows");
        }
        assertThat(count(null, "SELECT count(*) FROM effects WHERE note = ?", f.request.toString())).isZero();
        assertThat(one(null, "SELECT state FROM item WHERE id = '" + f.item + "'")).isEqualTo("UNRESOLVED");
    }

    @Test
    void a3_skipLockedFinalizerIsSkippedWithoutWaiting() throws Exception {
        Fixture f = fixture();
        try (Connection w = open(false); Connection r = open(false)) {
            baseline("A3", w);
            assertThat(gate(w, f.request)).isEqualTo(1);
            Future<Integer> skip = pool.submit(
                    () -> rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE SKIP LOCKED", f.request));
            assertThat(skip.get(30, TimeUnit.SECONDS)).as("CONTRADICTION: SKIP LOCKED must skip a gated row").isZero();
            r.rollback();
            w.rollback();
        }
    }

    @Test
    void a4_staleWorkerResumingAfterTerminalGetsNoRow() throws Exception {
        Fixture f = fixture();
        try (Connection r = open(false); Connection w = open(false)) {
            baseline("A4", w);
            rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request);
            update(r, "UPDATE request SET status = 'COMPLETED' WHERE id = ? AND status = 'OPEN'", f.request);
            r.commit();
            assertThat(gate(w, f.request)).as("CONTRADICTION: stale worker's gate must return no row").isZero();
            w.rollback();
        }
    }

    @Test
    void a5_negativeControl_anUnlockedPreCheckLetsEffectsCommitAfterTerminal() throws Exception {
        Fixture f = fixture();
        try (Connection w = open(false); Connection r = open(false)) {
            baseline("A5", w);
            assertThat(one(w, "SELECT status FROM request WHERE id = '" + f.request + "'")).isEqualTo("OPEN");
            rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request);
            update(r, "UPDATE request SET status = 'COMPLETED' WHERE id = ? AND status = 'OPEN'", f.request);
            r.commit();
            update(w, "INSERT INTO effects(note) VALUES (?)", f.request.toString());
            w.commit();
        }
        assertThat(one(null, "SELECT status FROM request WHERE id = '" + f.request + "'")).isEqualTo("COMPLETED");
        assertThat(count(null, "SELECT count(*) FROM effects WHERE note = ?", f.request.toString()))
                .as("effects committed after the terminal state (why a pre-check is insufficient)").isEqualTo(1);
    }

    @Test
    void a6_plainNonKeyStatusUpdateWhileTheGateIsHeld() throws Exception {
        Fixture f = fixture();
        try (Connection w = open(false); Connection p = open(true); Connection r = open(true)) {
            baseline("A6", w);
            assertThat(gate(w, f.request)).isEqualTo(1);
            // positive control: the gate really conflicts with FOR UPDATE
            String probe = sqlState(p, "SELECT id FROM request WHERE id = ? FOR UPDATE NOWAIT", f.request);
            precondition("55P03".equals(probe), "gate must conflict with FOR UPDATE NOWAIT (got " + probe + ")");
            exec(r, "SET lock_timeout = '5s'");
            Future<String> rf = pool.submit(() -> {
                try {
                    return "rows=" + update(r, "UPDATE request SET status = 'COMPLETED' WHERE id = ? AND status = 'OPEN'",
                            f.request);
                } catch (SQLException e) {
                    return "SQLSTATE=" + e.getSQLState();
                }
            });
            String observed = rf.get(30, TimeUnit.SECONDS);
            ev("A6 plain UPDATE of non-key status while KEY SHARE gate held: " + observed);
            w.rollback();
            assertThat(observed).as("CONTRADICTION of documented KEY SHARE / NO KEY UPDATE compatibility")
                    .isEqualTo("rows=1");
        }
    }

    @Test
    void a6b_schemaSensitivityControl_statusInAUniqueIndexMakesThePlainUpdateConflict() throws Exception {
        UUID id = UUID.randomUUID();
        try (Connection s = open(true)) {
            update(s, "INSERT INTO request_u(id, status) VALUES (?, 'OPEN')", id);
        }
        try (Connection w = open(false); Connection r = open(true)) {
            baseline("A6b", w);
            long wPid = pid(w);
            assertThat(rows(w, "SELECT status FROM request_u WHERE id = ? AND status = 'OPEN' FOR KEY SHARE", id))
                    .isEqualTo(1);
            Future<String> rf = pool.submit(() -> {
                try {
                    return "rows=" + update(r, "UPDATE request_u SET status = 'COMPLETED' WHERE id = ? AND status = 'OPEN'",
                            id);
                } catch (SQLException e) {
                    return "SQLSTATE=" + e.getSQLState();
                }
            });
            Long waiter = awaitBlockedByOrDone(wPid, rf);
            boolean blocked = waiter != null;
            ev("A6b unique(id,status) variant: blocked=" + blocked + " (schema-sensitivity control only)");
            w.rollback();
            assertThat(rf.get(30, TimeUnit.SECONDS)).isEqualTo("rows=1");
            assertThat(blocked).as("expected: a key-column update conflicts with KEY SHARE").isTrue();
        }
    }

    // ------------------------------------------------------------------ B: recheck and lock_timeout

    @Test
    void b1_readCommittedRecheck_gateReturnsNoRowAfterTheWaitedForTransition() throws Exception {
        Fixture f = fixture();
        try (Connection r = open(false); Connection w = open(false)) {
            baseline("B1", w);
            long rPid = pid(r);
            rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request);
            Future<Integer> wf = pool.submit(() -> gate(w, f.request));
            awaitBlockedBy(rPid, wf);
            update(r, "UPDATE request SET status = 'COMPLETED' WHERE id = ? AND status = 'OPEN'", f.request);
            r.commit();
            assertThat(wf.get(30, TimeUnit.SECONDS)).as("CONTRADICTION: stale OPEN must not be returned").isZero();
            assertThat(one(w, "SELECT status FROM request WHERE id = '" + f.request + "'")).isEqualTo("COMPLETED");
            w.rollback();
        }
    }

    @Test
    void b2_withoutTheStatusPredicateTheWaiterGetsTheRowButTheNewStatus() throws Exception {
        Fixture f = fixture();
        try (Connection r = open(false); Connection w = open(false)) {
            baseline("B2", w);
            long rPid = pid(r);
            rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request);
            Future<String> wf = pool.submit(
                    () -> one(w, "SELECT status FROM request WHERE id = '" + f.request + "' FOR KEY SHARE"));
            awaitBlockedBy(rPid, wf);
            update(r, "UPDATE request SET status = 'COMPLETED' WHERE id = ? AND status = 'OPEN'", f.request);
            r.commit();
            assertThat(wf.get(30, TimeUnit.SECONDS)).isEqualTo("COMPLETED");
            w.rollback();
        }
    }

    @Test
    void b3_whenTheLockHolderRollsBackTheWaiterProceedsOnOpen() throws Exception {
        Fixture f = fixture();
        try (Connection r = open(false); Connection w = open(false)) {
            baseline("B3", w);
            long rPid = pid(r);
            rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request);
            Future<Integer> wf = pool.submit(() -> gate(w, f.request));
            awaitBlockedBy(rPid, wf);
            r.rollback();
            assertThat(wf.get(30, TimeUnit.SECONDS)).isEqualTo(1);
            w.rollback();
        }
    }

    @Test
    void b4_setLocalDefaultDoesNotRestoreTheSessionValue() throws Exception {
        try (Connection c = open(true)) {
            exec(c, "SET lock_timeout = '1h'");
            c.setAutoCommit(false);
            exec(c, "SET LOCAL lock_timeout = '500ms'");
            assertThat(one(c, "SELECT current_setting('lock_timeout')")).isEqualTo("500ms");
            exec(c, "SET LOCAL lock_timeout = DEFAULT");
            String afterDefault = one(c, "SELECT current_setting('lock_timeout')");
            ev("B4 session='1h'; after SET LOCAL ... DEFAULT current=" + afterDefault);
            c.rollback();
            assertThat(afterDefault).as("DEFAULT is the configured default, not the session value").isNotEqualTo("1h");
            assertThat(one(c, "SELECT current_setting('lock_timeout')")).isEqualTo("1h");
        }
    }

    @Test
    void b5_saveOverrideRestoreIsExactAndTransactionScoped() throws Exception {
        Fixture f = fixture();
        try (Connection w = open(true)) {
            exec(w, "SET lock_timeout = '1h'");
            w.setAutoCommit(false);
            String saved = one(w, "SELECT current_setting('lock_timeout')");
            precondition("1h".equals(saved), "session pre-value is 1h, saw " + saved);
            one(w, "SELECT set_config('lock_timeout', '500ms', true)");
            assertThat(one(w, "SELECT current_setting('lock_timeout')")).isEqualTo("500ms");
            assertThat(gate(w, f.request)).isEqualTo(1);
            one(w, "SELECT set_config('lock_timeout', '" + saved + "', true)");
            assertThat(one(w, "SELECT current_setting('lock_timeout')")).as("exact restore after the gate")
                    .isEqualTo(saved);
            w.commit();
            assertThat(one(w, "SELECT current_setting('lock_timeout')")).as("session value after commit")
                    .isEqualTo("1h");
        }
    }

    @Test
    void b6_theRestoredValueIsInForceWhenALaterLockWaits() throws Exception {
        Fixture f = fixture();
        try (Connection blocker = open(false); Connection w = open(true)) {
            long bPid = pid(blocker);
            update(blocker, "UPDATE numbering SET seq = seq + 1 WHERE id = ?", f.numbering);
            exec(w, "SET lock_timeout = '1h'");
            w.setAutoCommit(false);
            String saved = one(w, "SELECT current_setting('lock_timeout')");
            one(w, "SELECT set_config('lock_timeout', '500ms', true)");
            assertThat(gate(w, f.request)).isEqualTo(1);
            one(w, "SELECT set_config('lock_timeout', '" + saved + "', true)");
            String effectiveBeforeWait = one(w, "SELECT current_setting('lock_timeout')");
            Future<Integer> wf = pool.submit(() -> update(w, "UPDATE numbering SET seq = seq + 1 WHERE id = ?",
                    f.numbering));
            awaitBlockedBy(bPid, wf);
            ev("B6 effective lock_timeout when the numbering wait began=" + effectiveBeforeWait);
            assertThat(effectiveBeforeWait).isEqualTo("1h");
            blocker.rollback();
            assertThat(wf.get(30, TimeUnit.SECONDS)).isEqualTo(1);
            w.rollback();
        }
    }

    @Test
    void b7_gateTimeoutIsSqlState55P03_andNothingLeaksIntoThePooledSession() throws Exception {
        Fixture f = fixture();
        try (Connection holder = open(false); Connection w = open(true)) {
            rows(holder, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request);
            exec(w, "SET lock_timeout = '1h'");
            w.setAutoCommit(false);
            String saved = one(w, "SELECT current_setting('lock_timeout')");
            one(w, "SELECT set_config('lock_timeout', '300ms', true)");
            String state = sqlState(w, GATE, f.request);
            assertThat(state).as("SQLSTATE of the bounded gate wait").isEqualTo("55P03");
            String nextInAborted = sqlState(w, "SELECT 1");
            ev("B7 gate timeout SQLSTATE=" + state + "; next statement in the aborted tx SQLSTATE=" + nextInAborted);
            w.rollback();
            assertThat(one(w, "SELECT current_setting('lock_timeout')")).as("session value after rollback")
                    .isEqualTo(saved);
            holder.rollback();
        }
    }

    // ------------------------------------------------------------------ C: foreign-key deadlock control and gated runs

    @Test
    void c0_control_naiveOrderDeadlocksOnTheFkCheckVersusTheFinalizerLock() throws Exception {
        Fixture f = fixture();
        try (Connection w = open(false); Connection r = open(false)) {
            baseline("C0", w);
            long wPid = pid(w);
            long rPid = pid(r);
            update(w, "UPDATE numbering SET seq = seq + 1 WHERE id = ?", f.numbering);
            rows(w, "SELECT id FROM shipment_stub WHERE id = ? FOR UPDATE", f.shipment);
            assertThat(update(w, ITEM_RESOLVE, f.item)).isEqualTo(1);
            CountDownLatch rHasRequest = new CountDownLatch(1);
            Future<String> rf = pool.submit(() -> outcome(r, () -> {
                rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request);
                rHasRequest.countDown();
                update(r, "UPDATE item SET state = 'UNRESOLVED' WHERE request_id = ? AND state = 'PENDING'", f.request);
            }));
            precondition(rHasRequest.await(30, TimeUnit.SECONDS), "finalizer obtained the request lock");
            long waiter = awaitBlockedBy(wPid, rf);
            precondition(waiter == rPid, "finalizer is waiting on the worker's item row");
            Future<String> wf = pool.submit(() -> outcome(w, () -> update(w, EVENT, f.request, f.item)));
            String rOut = rf.get(60, TimeUnit.SECONDS);
            String wOut = wf.get(60, TimeUnit.SECONDS);
            ev("C0 outcomes: finalizer=" + rOut + " worker=" + wOut);
            long deadlocks = List.of(rOut, wOut).stream().filter("40P01"::equals).count();
            String log = POSTGRES.getLogs();
            assertThat(deadlocks).as("exactly one session is the deadlock victim (identity not asserted)").isEqualTo(1);
            assertThat(List.of(rOut, wOut)).contains("OK");
            assertThat(log).contains("deadlock detected");
        }
    }

    @Test
    void c1_gatedWorkerIsNotWaitedOnByASkipLockedRecovery() throws Exception {
        Fixture f = fixture();
        try (Connection w = open(false); Connection r = open(false); Connection p = open(true)) {
            baseline("C1", w);
            long wPid = pid(w);
            assertThat(gate(w, f.request)).isEqualTo(1);
            update(w, "UPDATE numbering SET seq = seq + 1 WHERE id = ?", f.numbering);
            rows(w, "SELECT id FROM shipment_stub WHERE id = ? FOR UPDATE", f.shipment);
            assertThat(update(w, ITEM_RESOLVE, f.item)).isEqualTo(1);
            Future<Integer> skip = pool.submit(
                    () -> rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE SKIP LOCKED", f.request));
            assertThat(skip.get(30, TimeUnit.SECONDS)).isZero();
            r.rollback();
            assertThat(blockerCount(p, wPid)).as("worker has no blockers").isZero();
            update(w, EVENT, f.request, f.item);
            w.commit();
        }
    }

    @Test
    void c2_gatedWorkerVersusAPlainForUpdateFinalizerHasOnlyTheFinalizerToWorkerEdge() throws Exception {
        Fixture f = fixture();
        try (Connection w = open(false); Connection r = open(false); Connection p = open(true)) {
            baseline("C2", w);
            long wPid = pid(w);
            long rPid = pid(r);
            assertThat(gate(w, f.request)).isEqualTo(1);
            Future<Integer> rf = pool.submit(() -> rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request));
            long waiter = awaitBlockedBy(wPid, rf);
            precondition(waiter == rPid, "the finalizer is the waiter");
            assertThat(blockerCount(p, wPid)).as("no worker->finalizer edge").isZero();
            update(w, "UPDATE numbering SET seq = seq + 1 WHERE id = ?", f.numbering);
            rows(w, "SELECT id FROM shipment_stub WHERE id = ? FOR UPDATE", f.shipment);
            assertThat(update(w, ITEM_RESOLVE, f.item)).isEqualTo(1);
            update(w, EVENT, f.request, f.item);
            w.commit();
            assertThat(rf.get(30, TimeUnit.SECONDS)).isEqualTo(1);
            r.rollback();
        }
    }

    @Test
    void c3_finalizerFirstLeavesAGateWaitingWorkerHoldingNothing() throws Exception {
        Fixture f = fixture();
        try (Connection r = open(false); Connection w = open(false); Connection p = open(true)) {
            baseline("C3", w);
            long rPid = pid(r);
            rows(r, "SELECT id FROM request WHERE id = ? FOR UPDATE", f.request);
            update(r, "UPDATE item SET state = 'UNRESOLVED' WHERE request_id = ? AND state = 'PENDING'", f.request);
            Future<Integer> wf = pool.submit(() -> gate(w, f.request));
            awaitBlockedBy(rPid, wf);
            assertThat(rows(p, "SELECT id FROM numbering WHERE id = ? FOR UPDATE NOWAIT", f.numbering))
                    .as("worker holds no numbering lock").isEqualTo(1);
            assertThat(rows(p, "SELECT id FROM shipment_stub WHERE id = ? FOR UPDATE NOWAIT", f.shipment))
                    .as("worker holds no shipment lock").isEqualTo(1);
            update(r, "UPDATE request SET status = 'COMPLETED_WITH_UNRESOLVED' WHERE id = ? AND status = 'OPEN'", f.request);
            r.commit();
            assertThat(wf.get(30, TimeUnit.SECONDS)).isZero();
            w.rollback();
        }
    }

    // ------------------------------------------------------------------ harness

    private interface Body {
        void run() throws SQLException;
    }

    /** "OK" after commit, else the SQLSTATE after rollback (an aborted transaction must release its locks). */
    private static String outcome(Connection c, Body body) {
        try {
            body.run();
            c.commit();
            return "OK";
        } catch (SQLException e) {
            try {
                c.rollback();
            } catch (SQLException ignored) {
                // the connection is closed by the test
            }
            return e.getSQLState();
        }
    }

    private static Fixture fixture() throws SQLException {
        Fixture f = new Fixture(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        try (Connection c = open(true)) {
            update(c, "INSERT INTO request(id, status) VALUES (?, 'OPEN')", f.request);
            update(c, "INSERT INTO item(id, request_id, state) VALUES (?, ?, 'PENDING')", f.item, f.request);
            update(c, "INSERT INTO numbering(id, seq) VALUES (?, 0)", f.numbering);
            update(c, "INSERT INTO shipment_stub(id) VALUES (?)", f.shipment);
        }
        return f;
    }

    private static Connection raw() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection open(boolean autoCommit) throws SQLException {
        Connection c = raw();
        c.setAutoCommit(true);
        exec(c, "SET search_path TO " + SCHEMA);
        c.setAutoCommit(autoCommit);
        OPEN.add(c);
        return c;
    }

    private static void baseline(String name, Connection c) throws SQLException {
        String iso = one(c, "SELECT current_setting('transaction_isolation')");
        String lt = one(c, "SELECT current_setting('lock_timeout')");
        c.rollback();
        precondition("read committed".equals(iso), "isolation must be read committed, saw " + iso);
        ev(name + " isolation=" + iso + " lock_timeout=" + lt);
    }

    private static void precondition(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("HARNESS: precondition failed: " + what);
        }
    }

    private static void ev(String s) {
        System.out.println("[S1-EVIDENCE] " + s);
    }

    private static long pid(Connection c) throws SQLException {
        boolean ac = c.getAutoCommit();
        String v = one(c, "SELECT pg_backend_pid()");
        if (!ac) {
            c.commit();
        }
        return Long.parseLong(v);
    }

    private static int gate(Connection c, UUID request) throws SQLException {
        return rows(c, GATE, request);
    }

    private static int blockerCount(Connection p, long pid) throws SQLException {
        return Integer.parseInt(one(p, "SELECT cardinality(pg_blocking_pids(" + pid + "))"));
    }

    private static Long awaitBlockedBy(long holderPid, Future<?> f) throws Exception {
        Long pid = awaitBlockedByOrDone(holderPid, f);
        if (pid == null) {
            throw new AssertionError("HARNESS: the waiter finished before it was observed blocked by " + holderPid);
        }
        return pid;
    }

    /** Polls PostgreSQL's own lock state; null if the future completed first. Bounded at 30 s. */
    private static Long awaitBlockedByOrDone(long holderPid, Future<?> f) throws Exception {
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
                if (f.isDone()) {
                    return null;
                }
                LockSupport.parkNanos(2_000_000L);
            }
        }
        throw new AssertionError("HARNESS: nothing blocked by pid " + holderPid + " within 30 s");
    }

    private static void bind(PreparedStatement ps, Object[] params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            ps.setObject(i + 1, params[i]);
        }
    }

    private static int rows(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            int n = 0;
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    n++;
                }
            }
            return n;
        }
    }

    private static int count(Connection c, String sql, Object... params) throws SQLException {
        if (c == null) {
            try (Connection own = open(true)) {
                return count(own, sql, params);
            }
        }
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            return ps.executeUpdate();
        }
    }

    private static void exec(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static String one(Connection c, String sql) throws SQLException {
        if (c == null) {
            try (Connection own = open(true)) {
                return one(own, sql);
            }
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    /** The SQLSTATE the statement fails with, or null if it succeeds. */
    private static String sqlState(Connection c, String sql, Object... params) {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            ps.execute();
            return null;
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }
}
