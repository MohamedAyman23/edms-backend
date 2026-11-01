package com.almanara.edms.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupService;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupService.Signals;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupWorker;
import com.almanara.edms.support.EdmsApiIntegrationTest;
import com.zaxxer.hikari.HikariDataSource;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Government File storage cleanup under load, failure and lifecycle events (H1, H2, M2, M3, L5; restart and crash
 * recovery; concurrent workers), over real HTTP and PostgreSQL with the real local object store behind a spy. This
 * context deliberately runs on a connection pool of two (M2), two cleanup workers and a queue of eight (saturation),
 * with the worker's own poll pushed out of the way so each test polls explicitly. Deletes are made slow with latches,
 * never with sleeps. Not exercised: Cloudflare R2, several application instances (two workers stand in for them on
 * the shared database), a real process kill (the worker's stop/start and an expired claim stand in for it).
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
        "spring.datasource.hikari.maximum-pool-size=2",
        "spring.datasource.hikari.minimum-idle=1",
        "spring.datasource.hikari.connection-timeout=10000",
        "app.government-files.storage-cleanup.worker-threads=2",
        "app.government-files.storage-cleanup.queue-capacity=8",
        "app.government-files.storage-cleanup.poll-initial-delay=24h",
        "app.government-files.storage-cleanup.retention-initial-delay=24h",
        "app.government-files.storage-cleanup.shutdown-timeout=2s",
        "app.government-files.storage-cleanup.signal-log-interval=0s" })
class GovernmentFileStorageCleanupResilienceIT extends EdmsApiIntegrationTest {

    private static final byte[] CONTENT = "%PDF-1.4\ngovernment file content".getBytes(StandardCharsets.UTF_8);
    private static final Duration REQUEST_TARGET = Duration.ofSeconds(5);

    @MockitoSpyBean
    FileStorageService storage;

    @Autowired
    GovernmentFileStorageCleanupService storageCleanups;

    @Autowired
    GovernmentFileStorageCleanupWorker cleanupWorker;

    @Autowired
    DataSource dataSource;

    @Autowired
    MeterRegistry meterRegistry;

    private final List<CountDownLatch> latches = new ArrayList<>();

    @AfterEach
    void releaseAndRestart() throws Exception {
        latches.forEach(CountDownLatch::countDown);
        if (!cleanupWorker.isRunning()) {
            cleanupWorker.start();
        }
        assertThat(cleanupWorker.awaitIdle(Duration.ofSeconds(30))).isTrue();
        reset(storage);
    }

    private CountDownLatch latch() {
        CountDownLatch latch = new CountDownLatch(1);
        latches.add(latch);
        return latch;
    }

    // ------------------------------------------------------------------ fixtures

    private UUID createShipment() throws Exception {
        Response customer = post("/customers", Map.of("companyName", "IT GF Res Customer " + UUID.randomUUID()));
        customer.expect(201);
        HashMap<String, Object> body = new HashMap<>();
        body.put("customerId", customer.body().get("id").asString());
        body.put("vessel", "IT GF RES VESSEL");
        body.put("blNumber", "BL-" + UUID.randomUUID().toString().substring(0, 8));
        body.put("status", "PLANNED");
        Response shipment = post("/shipments", body);
        shipment.expect(201);
        return UUID.fromString(shipment.body().get("id").asString());
    }

    private String files(UUID shipment) {
        return "/shipments/" + shipment + "/government-files";
    }

    private UUID uploaded(UUID shipment, String name) throws Exception {
        Response r = postMultipart(files(shipment), Map.of("description", "it"), name, CONTENT);
        r.expect(200);
        return UUID.fromString(r.body().get("id").asString());
    }

    private String keyOf(UUID file) {
        return jdbc.queryForObject("select storage_key from edms.government_files where id = ?", String.class, file);
    }

    private List<String> keysOf(UUID shipment) {
        return jdbc.queryForList("select storage_key from edms.government_files where shipment_id = ?", String.class,
                shipment);
    }

    /** A soft-deleted shipment with {@code count} files; their storage keys. */
    private List<String> shipmentReadyToPurge(UUID shipment, int count) throws Exception {
        for (int i = 0; i < count; i++) {
            uploaded(shipment, "file-" + i + ".pdf");
        }
        List<String> keys = keysOf(shipment);
        delete("/shipments/" + shipment).expect(204);
        return keys;
    }

    private List<String> cleanupsOf(String storageKey) {
        return jdbc.queryForList("select status || ':' || coalesce(outcome, '-') || ':' || attempts || ':' || reason "
                + "from edms.government_file_storage_cleanups where storage_key = ? order by created_at", String.class,
                storageKey);
    }

    private UUID cleanupIdOf(String storageKey) {
        return jdbc.queryForObject("select id from edms.government_file_storage_cleanups where storage_key = ?",
                UUID.class, storageKey);
    }

    private int openCleanupsOf(UUID shipment) {
        return jdbc.queryForObject("select count(*) from edms.government_file_storage_cleanups where shipment_id = ? "
                + "and status <> 'COMPLETED'", Integer.class, shipment);
    }

    private double deferred() {
        Counter counter = meterRegistry.find("edms.gf.storage.cleanup.deferred").counter();
        return counter == null ? 0 : counter.count();
    }

    /**
     * Until the shipment has no open cleanup, bounded: makes its unclaimed open cleanups due (a backoff or a
     * verification delay would otherwise hold them), polls, and waits for the workers.
     */
    private void drain(UUID shipment) throws Exception {
        for (int round = 0; round < 50 && openCleanupsOf(shipment) > 0; round++) {
            jdbc.update("update edms.government_file_storage_cleanups set next_attempt_at = now() - interval '1 second'"
                    + " where shipment_id = ? and status <> 'COMPLETED' and claim_token is null", shipment);
            cleanupWorker.pollNow();
            assertThat(cleanupWorker.awaitIdle(Duration.ofSeconds(30))).isTrue();
        }
        assertThat(openCleanupsOf(shipment)).as("every cleanup processed").isZero();
    }

    /** Makes every delete wait for {@code release}; records per-key concurrency, counts and threads. */
    private record SlowDeletes(Map<String, AtomicInteger> running, Map<String, AtomicInteger> peak,
            Map<String, AtomicInteger> calls, Set<String> threads, AtomicInteger entered) {
    }

    private SlowDeletes slowDeletes(CountDownLatch release) {
        SlowDeletes slow = new SlowDeletes(new ConcurrentHashMap<>(), new ConcurrentHashMap<>(),
                new ConcurrentHashMap<>(), ConcurrentHashMap.newKeySet(), new AtomicInteger());
        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            int now = slow.running().computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
            slow.peak().computeIfAbsent(key, k -> new AtomicInteger()).accumulateAndGet(now, Math::max);
            slow.calls().computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
            slow.threads().add(Thread.currentThread().getName());
            slow.entered().incrementAndGet();
            try {
                if (!release.await(60, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("delete never released");
                }
            } catch (InterruptedException e) {
                throw new IllegalStateException("delete interrupted", e);
            } finally {
                slow.running().get(key).decrementAndGet();
            }
            return invocation.callRealMethod();
        }).when(storage).deleteFile(anyString());
        return slow;
    }

    private static void awaitTrue(java.util.function.BooleanSupplier condition, Duration timeout, String what)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as(what).isLessThan(deadline);
            Thread.sleep(20);
        }
    }

    // ------------------------------------------------------------------ H1: large purge, slow store, saturation

    /**
     * A Shipment purge of 50 files while every delete is slow: the request commits and returns within the target
     * without waiting for any delete; all 50 records are durable; the bounded queue overflows and what does not fit
     * stays in the database for the poll; afterwards every object is deleted exactly once, never twice at the same
     * time, only on cleanup threads, and another shipment's file is never touched.
     */
    @Test
    void aLargeShipmentPurgeWithSlowStorageReturnsAtOnceAndEveryObjectIsDeletedOnce() throws Exception {
        UUID other = createShipment();
        UUID otherFile = uploaded(other, "other.pdf");
        String otherKey = keyOf(otherFile);
        UUID shipment = createShipment();
        List<String> keys = shipmentReadyToPurge(shipment, 50);
        assertThat(keys).hasSize(50);
        CountDownLatch release = latch();
        SlowDeletes slow = slowDeletes(release);
        double deferredBefore = deferred();

        long started = System.nanoTime();
        delete("/shipments/" + shipment + "/purge").expect(204);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(elapsed).as("database purge within the request-time target").isLessThan(REQUEST_TARGET);
        assertThat(jdbc.queryForObject("select count(*) from edms.shipments where id = ?", Integer.class, shipment))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from edms.government_file_storage_cleanups "
                + "where shipment_id = ? and reason = 'SHIPMENT_PURGE'", Integer.class, shipment))
                .as("every record durable").isEqualTo(50);
        awaitTrue(() -> slow.entered().get() == 2, Duration.ofSeconds(10), "both workers busy");
        assertThat(keys).as("the request did not wait for the deletes").allMatch(storage::fileExists);
        assertThat(deferred() - deferredBefore).as("50 - (2 running + 8 queued) left for the poll").isEqualTo(40.0);
        assertThat(openCleanupsOf(shipment)).isEqualTo(50);

        release.countDown();
        drain(shipment);

        for (String key : keys) {
            assertThat(cleanupsOf(key)).as(key).containsExactly("COMPLETED:DELETED:1:SHIPMENT_PURGE");
            assertThat(storage.fileExists(key)).as(key).isFalse();
            assertThat(slow.calls().get(key).get()).as("deleted once: " + key).isEqualTo(1);
            assertThat(slow.peak().get(key).get()).as("never concurrently: " + key).isEqualTo(1);
        }
        assertThat(slow.threads()).allMatch(name -> name.startsWith("gf-storage-cleanup-"));
        assertThat(storage.fileExists(otherKey)).as("another shipment's object").isTrue();
        verify(storage, never()).deleteFile(otherKey);
        assertThat(getBytes(files(other) + "/" + otherFile + "/download").body()).isEqualTo(CONTENT);
    }

    // ------------------------------------------------------------------ restart, shutdown, crash with a claim

    /** Records written while the worker is stopped (restart, crash) are all processed once it runs again. */
    @Test
    void outstandingRecordsAreProcessedAfterARestart(CapturedOutput output) throws Exception {
        UUID shipment = createShipment();
        List<String> keys = shipmentReadyToPurge(shipment, 3);

        cleanupWorker.stop();
        delete("/shipments/" + shipment + "/purge").expect(204);
        assertThat(output).contains(GovernmentFileStorageCleanupWorker.MARKER_DEFERRED);
        assertThat(openCleanupsOf(shipment)).isEqualTo(3);
        assertThat(keys).allMatch(storage::fileExists);
        verify(storage, never()).deleteFile(anyString());

        cleanupWorker.start();
        drain(shipment);
        for (String key : keys) {
            assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:1:SHIPMENT_PURGE");
            assertThat(storage.fileExists(key)).isFalse();
        }
    }

    /**
     * A worker that died holding a claim (simulated: the claim committed, no result recorded): nobody touches the
     * cleanup while the claim lease runs; once it has run out, another worker takes it over and finishes it.
     */
    @Test
    void aCrashedWorkersClaimIsTakenOverOnceItsLeaseEnds() throws Exception {
        UUID shipment = createShipment();
        List<String> keys = shipmentReadyToPurge(shipment, 1);
        cleanupWorker.stop();
        delete("/shipments/" + shipment + "/purge").expect(204);
        cleanupWorker.start();
        String key = keys.get(0);
        UUID crashedClaim = UUID.randomUUID();
        jdbc.update("update edms.government_file_storage_cleanups set claim_token = ?, attempts = 1, "
                + "last_attempt_at = now(), next_attempt_at = now() + interval '5 minutes' where storage_key = ?",
                crashedClaim, key);

        cleanupWorker.pollNow();
        assertThat(cleanupWorker.awaitIdle(Duration.ofSeconds(10))).isTrue();
        assertThat(storageCleanups.attempt(cleanupIdOf(key))).as("held by the lease").isFalse();
        verify(storage, never()).deleteFile(key);
        assertThat(cleanupsOf(key)).containsExactly("PENDING:-:1:SHIPMENT_PURGE");

        jdbc.update("update edms.government_file_storage_cleanups set next_attempt_at = now() - interval '1 second' "
                + "where storage_key = ?", key);
        drain(shipment);
        assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:2:SHIPMENT_PURGE");
        assertThat(jdbc.queryForObject("select claim_token from edms.government_file_storage_cleanups "
                + "where storage_key = ?", UUID.class, key)).isNull();
        assertThat(storage.fileExists(key)).isFalse();
    }

    /** Stopping during a hung delete is bounded; the interrupted cleanup stays open and completes after a restart. */
    @Test
    void stoppingDuringAHungDeleteIsBoundedAndTheCleanupResumesAfterRestart() throws Exception {
        UUID shipment = createShipment();
        List<String> keys = shipmentReadyToPurge(shipment, 1);
        SlowDeletes slow = slowDeletes(latch());

        delete("/shipments/" + shipment + "/purge").expect(204);
        awaitTrue(() -> slow.entered().get() == 1, Duration.ofSeconds(10), "the delete started");

        long started = System.nanoTime();
        cleanupWorker.stop();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).as("bounded by shutdown-timeout")
                .isLessThan(Duration.ofSeconds(6));
        String key = keys.get(0);
        assertThat(cleanupsOf(key)).as("open after the interrupted attempt").singleElement().asString()
                .doesNotStartWith("COMPLETED");
        assertThat(storage.fileExists(key)).isTrue();

        reset(storage);
        cleanupWorker.start();
        jdbc.update("update edms.government_file_storage_cleanups set next_attempt_at = now() - interval '1 second' "
                + "where storage_key = ?", key);
        drain(shipment);
        assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:2:SHIPMENT_PURGE");
        assertThat(storage.fileExists(key)).isFalse();
    }

    // ------------------------------------------------------------------ competing workers

    /**
     * FOR UPDATE SKIP LOCKED: a worker never waits for a cleanup another transaction holds, it skips it; and of two
     * workers racing for one due cleanup, exactly one claims it and calls the store.
     */
    @Test
    void competingWorkersClaimACleanupExactlyOnce() throws Exception {
        UUID shipment = createShipment();
        List<String> keys = shipmentReadyToPurge(shipment, 2);
        cleanupWorker.stop();
        delete("/shipments/" + shipment + "/purge").expect(204);
        cleanupWorker.start();
        UUID locked = cleanupIdOf(keys.get(0));
        UUID raced = cleanupIdOf(keys.get(1));

        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (var s = c.prepareStatement("select id from edms.government_file_storage_cleanups where id = ? "
                    + "for update")) {
                s.setObject(1, locked);
                s.executeQuery();
            }
            long started = System.nanoTime();
            assertThat(storageCleanups.attempt(locked)).as("skipped, not waited for").isFalse();
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
            c.rollback();
        }
        verify(storage, never()).deleteFile(keys.get(0));
        assertThat(storageCleanups.attempt(locked)).isTrue();

        CountDownLatch release = latch();
        SlowDeletes slow = slowDeletes(release);
        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(() -> storageCleanups.attempt(raced));
        awaitTrue(() -> slow.entered().get() == 1, Duration.ofSeconds(10), "the first worker claimed it");
        assertThat(storageCleanups.attempt(raced)).as("the second worker").isFalse();
        release.countDown();
        assertThat(first.get(30, TimeUnit.SECONDS)).isTrue();
        assertThat(slow.calls().get(keys.get(1)).get()).isEqualTo(1);
        assertThat(cleanupsOf(keys.get(1))).containsExactly("COMPLETED:DELETED:1:SHIPMENT_PURGE");
    }

    /** A worker holding an id read before another worker's failure set the backoff must not run it again. */
    @Test
    void theDueTimeIsRecheckedUnderTheLock() throws Exception {
        UUID shipment = createShipment();
        String key = shipmentReadyToPurge(shipment, 1).get(0);
        cleanupWorker.stop();
        delete("/shipments/" + shipment + "/purge").expect(204);
        cleanupWorker.start();
        UUID id = cleanupIdOf(key);
        assertThat(storageCleanups.dueIds(1000)).contains(id);
        doThrow(new RuntimeException("injected")).when(storage).deleteFile(key);

        assertThat(storageCleanups.attempt(id)).isFalse();
        assertThat(storageCleanups.attempt(id)).as("the stale reader").isFalse();

        verify(storage, times(1)).deleteFile(key);
        assertThat(cleanupsOf(key)).containsExactly("FAILED:-:1:SHIPMENT_PURGE");
    }

    // ------------------------------------------------------------------ M2: connection pool pressure

    /**
     * Four uploads whose row insert fails and four Shipment purges, all at once, on a pool of two connections. No
     * request ever needs a second connection while holding one, so nothing waits for the pool timeout or deadlocks;
     * every upload intent and purge record is durable and ends correctly.
     */
    @Test
    void failingUploadsAndPurgesUnderASmallPoolNeverExhaustIt(CapturedOutput output) throws Exception {
        assertThat(((HikariDataSource) dataSource).getMaximumPoolSize()).as("the pool under test").isEqualTo(2);
        String marker = "IT-GF-POOL-FAIL";
        jdbc.execute("""
                create or replace function edms.it_gf_pool_fail() returns trigger language plpgsql as $$
                begin
                    if new.description = '%s' then raise exception 'injected database failure'; end if;
                    return new;
                end $$""".formatted(marker));
        jdbc.execute("drop trigger if exists it_gf_pool_fail on edms.government_files");
        jdbc.execute("create trigger it_gf_pool_fail before insert on edms.government_files "
                + "for each row execute function edms.it_gf_pool_fail()");
        try {
            UUID uploadTarget = createShipment();
            List<UUID> purgeTargets = new ArrayList<>();
            List<String> purgeKeys = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                UUID shipment = createShipment();
                purgeKeys.addAll(shipmentReadyToPurge(shipment, 1));
                purgeTargets.add(shipment);
            }

            ExecutorService pool = Executors.newFixedThreadPool(8);
            CyclicBarrier start = new CyclicBarrier(8);
            List<Future<Integer>> uploads = new ArrayList<>();
            List<Future<Integer>> purges = new ArrayList<>();
            try {
                for (int i = 0; i < 4; i++) {
                    int n = i;
                    uploads.add(pool.submit(() -> {
                        start.await(30, TimeUnit.SECONDS);
                        return postMultipart(files(uploadTarget), Map.of("description", marker), "fail-" + n + ".pdf",
                                CONTENT).status();
                    }));
                    UUID shipment = purgeTargets.get(i);
                    purges.add(pool.submit(() -> {
                        start.await(30, TimeUnit.SECONDS);
                        return delete("/shipments/" + shipment + "/purge").status();
                    }));
                }
                for (Future<Integer> upload : uploads) {
                    assertThat(upload.get(60, TimeUnit.SECONDS)).as("upload refused by the database")
                            .isGreaterThanOrEqualTo(500);
                }
                for (Future<Integer> purge : purges) {
                    assertThat(purge.get(60, TimeUnit.SECONDS)).as("purge").isEqualTo(204);
                }
            } finally {
                pool.shutdownNow();
            }

            assertThat(output).doesNotContain("Connection is not available").doesNotContain("deadlock detected");
            List<String> intentKeys = jdbc.queryForList("select storage_key from edms.government_file_storage_cleanups "
                    + "where shipment_id = ? and reason = 'UPLOAD_INTENT'", String.class, uploadTarget);
            assertThat(intentKeys).as("every failed upload's intent is durable").hasSize(4);
            assertThat(cleanupWorker.awaitIdle(Duration.ofSeconds(30))).isTrue();
            drain(uploadTarget);
            for (String key : intentKeys) {
                assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:2:UPLOAD_INTENT");
                assertThat(storage.fileExists(key)).isFalse();
            }
            for (UUID shipment : purgeTargets) {
                drain(shipment);
            }
            for (String key : purgeKeys) {
                assertThat(cleanupsOf(key)).containsExactly("COMPLETED:DELETED:1:SHIPMENT_PURGE");
                assertThat(storage.fileExists(key)).isFalse();
            }
            assertThat(jdbc.queryForObject("select count(*) from edms.government_files where shipment_id = ?",
                    Integer.class, uploadTarget)).isZero();
        } finally {
            jdbc.execute("drop trigger if exists it_gf_pool_fail on edms.government_files");
            jdbc.execute("drop function if exists edms.it_gf_pool_fail()");
        }
    }

    // ------------------------------------------------------------------ M3: scheduler isolation

    /**
     * Both cleanup workers are stuck in deletes and more cleanups wait in their queue, yet the outbox publisher keeps
     * running on the application's scheduler: a pending probe message is picked up within its interval (5 s). The
     * probe has no route, so the publisher marks it FAILED without touching the broker; it is removed afterwards.
     */
    @Test
    void blockedCleanupsNeverHoldUpTheOutboxPublisher() throws Exception {
        UUID shipment = createShipment();
        shipmentReadyToPurge(shipment, 4);
        CountDownLatch release = latch();
        SlowDeletes slow = slowDeletes(release);
        delete("/shipments/" + shipment + "/purge").expect(204);
        awaitTrue(() -> slow.entered().get() == 2, Duration.ofSeconds(10), "both workers stuck");

        UUID probe = UUID.randomUUID();
        jdbc.update("insert into edms.outbox_messages(id, aggregate_id, type, payload, status, created_at) "
                + "values (?, ?, 'IT_GF_SCHEDULER_PROBE', '{}', 'PENDING', ?)", probe, UUID.randomUUID(),
                Timestamp.from(Instant.now().minusSeconds(60)));
        try {
            awaitTrue(() -> !"PENDING".equals(jdbc.queryForObject("select status from edms.outbox_messages "
                    + "where id = ?", String.class, probe)), Duration.ofSeconds(15),
                    "the outbox publisher ran while the cleanups were blocked");
            assertThat(jdbc.queryForObject("select last_error from edms.outbox_messages where id = ?", String.class,
                    probe)).contains("No outbox route");
            assertThat(slow.entered().get()).as("the cleanups are still blocked").isEqualTo(2);
            assertThat(slow.threads()).allMatch(name -> name.startsWith("gf-storage-cleanup-"));
        } finally {
            jdbc.update("delete from edms.outbox_messages where id = ?", probe);
        }
        release.countDown();
        drain(shipment);
    }

    // ------------------------------------------------------------------ H2: signals

    /** The signals equal the database state; a FAILED or old open cleanup raises the backlog marker and gauges. */
    @Test
    void theSignalsMatchTheDatabaseAndRaiseTheBacklogMarker(CapturedOutput output) throws Exception {
        UUID failedId = UUID.randomUUID();
        UUID completedId = UUID.randomUUID();
        try {
            jdbc.update("insert into edms.government_file_storage_cleanups(id, storage_key, reason, status, attempts, "
                    + "last_error, created_at, next_attempt_at) values (?, 'it/signals/failed', 'SHIPMENT_PURGE', "
                    + "'FAILED', 3, 'RuntimeException: x', now() - interval '3 hours', now() + interval '1 hour')",
                    failedId);
            jdbc.update("insert into edms.government_file_storage_cleanups(id, storage_key, reason, status, outcome, "
                    + "attempts, completed_at) values (?, 'it/signals/done', 'SHIPMENT_PURGE', 'COMPLETED', 'DELETED',"
                    + " 1, now() + interval '1 minute')", completedId);

            Signals signals = cleanupWorker.refreshSignals();

            assertThat(signals.open()).isEqualTo(jdbc.queryForObject("select count(*) from "
                    + "edms.government_file_storage_cleanups where status <> 'COMPLETED'", Long.class));
            assertThat(signals.failed()).isEqualTo(jdbc.queryForObject("select count(*) from "
                    + "edms.government_file_storage_cleanups where status = 'FAILED'", Long.class)).isPositive();
            assertThat(signals.oldestOpenAgeSeconds()).isBetween(3 * 3600L - 5, jdbc.queryForObject(
                    "select floor(extract(epoch from now() - min(created_at)))::bigint from "
                            + "edms.government_file_storage_cleanups where status <> 'COMPLETED'", Long.class) + 5);
            assertThat(signals.lastCompletedEpochSecond()).isEqualTo(jdbc.queryForObject(
                    "select floor(extract(epoch from max(completed_at)))::bigint from "
                            + "edms.government_file_storage_cleanups where status = 'COMPLETED'", Long.class));
            assertThat(meterRegistry.get("edms.gf.storage.cleanup.failed").gauge().value())
                    .isEqualTo((double) signals.failed());
            assertThat(meterRegistry.get("edms.gf.storage.cleanup.open").gauge().value())
                    .isEqualTo((double) signals.open());
            assertThat(output).contains(GovernmentFileStorageCleanupWorker.MARKER_BACKLOG)
                    .contains("failed=" + signals.failed());
        } finally {
            jdbc.update("delete from edms.government_file_storage_cleanups where id in (?, ?)", failedId, completedId);
        }
    }

    // ------------------------------------------------------------------ L5: retention

    /**
     * Retention deletes COMPLETED cleanups older than the retention period only, in bounded batches, skipping a row
     * another transaction holds; open cleanups of any age and every audit row stay.
     */
    @Test
    void retentionDeletesOnlyOldCompletedCleanupsInBoundedBatches(CapturedOutput output) throws Exception {
        UUID shipment = createShipment();
        List<String> keys = shipmentReadyToPurge(shipment, 1);
        delete("/shipments/" + shipment + "/purge").expect(204);
        drain(shipment);
        UUID realCleanup = cleanupIdOf(keys.get(0));
        int auditRows = jdbc.queryForObject("select count(*) from edms.audit_logs where entity_type = "
                + "'GovernmentFileStorageCleanup' and entity_id = ?", Integer.class, realCleanup.toString());
        assertThat(auditRows).isPositive();

        String tag = "it/retention/" + UUID.randomUUID() + "/";
        jdbc.update("update edms.government_file_storage_cleanups set completed_at = now() - interval '200 days' "
                + "where id = ?", realCleanup);
        for (int i = 0; i < 4; i++) {
            jdbc.update("insert into edms.government_file_storage_cleanups(storage_key, reason, status, outcome, "
                    + "attempts, completed_at) values (?, 'SHIPMENT_PURGE', 'COMPLETED', 'DELETED', 1, "
                    + "now() - interval '200 days')", tag + "old-" + i);
        }
        jdbc.update("insert into edms.government_file_storage_cleanups(storage_key, reason, status, outcome, attempts, "
                + "completed_at) values (?, 'SHIPMENT_PURGE', 'COMPLETED', 'DELETED', 1, now() - interval '179 days')",
                tag + "young");
        jdbc.update("insert into edms.government_file_storage_cleanups(storage_key, reason, status, attempts, "
                + "created_at, next_attempt_at) values (?, 'SHIPMENT_PURGE', 'FAILED', 9, now() - interval '400 days',"
                + " now() + interval '1 hour')", tag + "failed");
        jdbc.update("insert into edms.government_file_storage_cleanups(storage_key, reason, created_at, "
                + "next_attempt_at) values (?, 'SHIPMENT_PURGE', now() - interval '400 days', now() + interval '1 hour')",
                tag + "pending");
        try {
            Instant cutoff = Instant.now().minus(Duration.ofDays(180));
            int before = jdbc.queryForObject("select count(*) from edms.government_file_storage_cleanups "
                    + "where status = 'COMPLETED' and completed_at < ?", Integer.class, Timestamp.from(cutoff));
            assertThat(before).isGreaterThanOrEqualTo(5);

            assertThat(storageCleanups.purgeCompletedBefore(cutoff, 2, 1)).as("one batch of two").isEqualTo(2);

            UUID heldId = jdbc.queryForObject("select id from edms.government_file_storage_cleanups where status = "
                    + "'COMPLETED' and completed_at < ? order by completed_at limit 1", UUID.class,
                    Timestamp.from(cutoff));
            try (Connection c = dataSource.getConnection()) {
                c.setAutoCommit(false);
                try (var s = c.prepareStatement("select id from edms.government_file_storage_cleanups where id = ? "
                        + "for update")) {
                    s.setObject(1, heldId);
                    s.executeQuery();
                }
                cleanupWorker.runRetention();
                assertThat(jdbc.queryForObject("select count(*) from edms.government_file_storage_cleanups "
                        + "where status = 'COMPLETED' and completed_at < ?", Integer.class, Timestamp.from(cutoff)))
                        .as("only the held row is left").isEqualTo(1);
                c.rollback();
            }
            assertThat(output).contains(GovernmentFileStorageCleanupWorker.MARKER_RETENTION);
            cleanupWorker.runRetention();
            assertThat(jdbc.queryForObject("select count(*) from edms.government_file_storage_cleanups where id = ?",
                    Integer.class, heldId)).as("deleted by the next run").isZero();

            assertThat(jdbc.queryForList("select storage_key from edms.government_file_storage_cleanups "
                    + "where storage_key like ? order by storage_key", String.class, tag + "%"))
                    .containsExactly(tag + "failed", tag + "pending", tag + "young");
            assertThat(jdbc.queryForObject("select count(*) from edms.audit_logs where entity_type = "
                    + "'GovernmentFileStorageCleanup' and entity_id = ?", Integer.class, realCleanup.toString()))
                    .as("audit rows are never deleted").isEqualTo(auditRows);
        } finally {
            jdbc.update("delete from edms.government_file_storage_cleanups where storage_key like ?", tag + "%");
        }
    }
}
