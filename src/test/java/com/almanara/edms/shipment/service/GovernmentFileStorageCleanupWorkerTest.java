package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.almanara.edms.shipment.config.GovernmentFileStorageCleanupProperties;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupService.Signals;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * The cleanup worker's bounds and lifecycle without a database: a full queue defers instead of blocking or losing,
 * nothing runs before the commit, stop is bounded, and the signals reach the gauges and the log markers.
 */
@ExtendWith(OutputCaptureExtension.class)
class GovernmentFileStorageCleanupWorkerTest {

    private final GovernmentFileStorageCleanupService cleanups = mock(GovernmentFileStorageCleanupService.class);
    private final GovernmentFileStorageCleanupProperties properties = new GovernmentFileStorageCleanupProperties();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final CountDownLatch release = new CountDownLatch(1);
    private final Set<UUID> attempted = ConcurrentHashMap.newKeySet();
    private GovernmentFileStorageCleanupWorker worker;

    @SuppressWarnings("unchecked")
    private GovernmentFileStorageCleanupWorker start(int threads, int queue) {
        properties.setWorkerThreads(threads);
        properties.setQueueCapacity(queue);
        properties.setShutdownTimeout(Duration.ofMillis(300));
        ObjectProvider<MeterRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(registry);
        worker = new GovernmentFileStorageCleanupWorker(cleanups, properties, provider);
        worker.start();
        return worker;
    }

    /** Every attempt blocks until released (or interrupted); the ids reached are recorded. */
    private void blockAttempts() {
        when(cleanups.attemptQuietly(any())).thenAnswer(inv -> {
            attempted.add(inv.getArgument(0));
            release.await(10, TimeUnit.SECONDS);
            return true;
        });
    }

    @AfterEach
    void stop() {
        release.countDown();
        if (worker != null) {
            worker.stop();
        }
    }

    private static List<UUID> ids(int count) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(UUID.randomUUID());
        }
        return ids;
    }

    /** H1: a full queue never blocks the caller and never drops a record: what does not fit stays for the poll. */
    @Test
    void aFullQueueDefersWithoutBlockingAndCountsIt(CapturedOutput output) throws Exception {
        blockAttempts();
        start(1, 2);
        List<UUID> ids = ids(6);

        long started = System.nanoTime();
        int queued = worker.dispatch(ids);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).as("dispatch never waits").isLessThan(
                Duration.ofSeconds(1));

        assertThat(queued).as("one running, two queued").isEqualTo(3);
        assertThat(registry.get("edms.gf.storage.cleanup.deferred").counter().count()).isEqualTo(3.0);
        assertThat(output).contains(GovernmentFileStorageCleanupWorker.MARKER_DEFERRED).contains("count=3");

        release.countDown();
        assertThat(worker.awaitIdle(Duration.ofSeconds(10))).isTrue();
        assertThat(attempted).hasSize(3).isSubsetOf(ids);
        verify(cleanups, never()).dueIds(anyInt());
    }

    /** An id already queued or running is not queued twice (the poller re-reads due ids). */
    @Test
    void aCleanupAlreadyInFlightIsNotQueuedAgain() throws Exception {
        blockAttempts();
        start(1, 5);
        UUID id = UUID.randomUUID();

        assertThat(worker.dispatch(List.of(id))).isEqualTo(1);
        assertThat(worker.dispatch(List.of(id, id))).isZero();

        release.countDown();
        assertThat(worker.awaitIdle(Duration.ofSeconds(10))).isTrue();
        verify(cleanups, times(1)).attemptQuietly(id);
        // done: it may be queued again
        assertThat(worker.dispatch(List.of(id))).isEqualTo(1);
    }

    /** The request hands over only after its commit; a rollback hands over nothing. The callback never throws. */
    @Test
    void dispatchHappensAfterTheCommitOnly() throws Exception {
        when(cleanups.attemptQuietly(any())).thenReturn(true);
        start(1, 5);
        UUID committed = UUID.randomUUID();
        UUID rolledBack = UUID.randomUUID();

        TransactionSynchronizationManager.initSynchronization();
        try {
            worker.dispatchAfterCommit(List.of(committed));
            Thread.sleep(100);
            verify(cleanups, never()).attemptQuietly(any());
            TransactionSynchronizationUtils.triggerAfterCommit();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.initSynchronization();
        try {
            worker.dispatchAfterCommit(List.of(rolledBack));
            TransactionSynchronizationUtils.invokeAfterCompletion(
                    TransactionSynchronizationManager.getSynchronizations(),
                    TransactionSynchronization.STATUS_ROLLED_BACK);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(worker.awaitIdle(Duration.ofSeconds(10))).isTrue();
        verify(cleanups).attemptQuietly(committed);
        verify(cleanups, never()).attemptQuietly(rolledBack);
    }

    /**
     * F7: a cleanup that ignores the interrupt (a store call stuck in I/O) keeps stop to shutdown-timeout plus
     * interrupt-grace, not twice the shutdown timeout; the abandoned row stays in the database.
     */
    @Test
    void stopAfterTheInterruptWaitsOnlyTheInterruptGrace() throws Exception {
        when(cleanups.attemptQuietly(any())).thenAnswer(inv -> {
            attempted.add(inv.getArgument(0));
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (release.getCount() > 0 && System.nanoTime() < end) {
                try {
                    release.await(50, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                    // deliberately not interruptible
                }
            }
            return true;
        });
        start(1, 5);
        properties.setShutdownTimeout(Duration.ofSeconds(2));
        properties.setInterruptGrace(Duration.ofMillis(200));
        UUID id = UUID.randomUUID();
        worker.dispatch(List.of(id));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!attempted.contains(id) && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(attempted).contains(id);

        long started = System.nanoTime();
        worker.stop();
        Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertThat(took).as("shutdown-timeout reached").isGreaterThanOrEqualTo(Duration.ofMillis(1900));
        assertThat(took).as("then only the interrupt grace, not a second shutdown-timeout")
                .isLessThan(Duration.ofMillis(3500));
        assertThat(worker.isRunning()).isFalse();
    }

    /** M3: stop waits a bounded time, then interrupts; later dispatches are deferred to the database. */
    @Test
    void stopIsBoundedAndAStoppedWorkerDefers(CapturedOutput output) throws Exception {
        blockAttempts();
        when(cleanups.signals()).thenReturn(new Signals(0, 0, 0, 0));
        start(1, 5);
        worker.dispatch(ids(3));

        long started = System.nanoTime();
        worker.stop();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).as("bounded by shutdown-timeout")
                .isLessThan(Duration.ofSeconds(3));
        assertThat(worker.isRunning()).isFalse();
        assertThat(output).contains("unfinished; they stay in the database");

        assertThat(worker.dispatch(ids(2))).isZero();
        assertThat(worker.pollNow()).isZero();
        verify(cleanups, never()).dueIds(anyInt());
        assertThat(output).contains(GovernmentFileStorageCleanupWorker.MARKER_DEFERRED).contains("count=2");

        // restart: the worker runs again
        worker.start();
        assertThat(worker.isRunning()).isTrue();
    }

    /** A poll reads at most the batch size and never more than the free queue space. */
    @Test
    void aPollReadsNoMoreThanTheFreeQueueSpace() throws Exception {
        blockAttempts();
        properties.setBatchSize(50);
        start(1, 4);
        when(cleanups.signals()).thenReturn(new Signals(0, 0, 0, 0));
        worker.dispatch(ids(3));
        Thread.sleep(100);

        worker.pollNow();

        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(cleanups).dueIds(limit.capture());
        assertThat(limit.getValue()).as("4 slots, 2 taken").isEqualTo(2);
    }

    /** H2: the signals reach the gauges; the backlog marker is logged once per interval while the condition holds. */
    @Test
    void signalsFeedTheGaugesAndTheRateLimitedBacklogMarker(CapturedOutput output) {
        start(1, 5);
        when(cleanups.signals()).thenReturn(new Signals(3, 0, 10, 1_793_000_000L));
        worker.refreshSignals();
        assertThat(registry.get("edms.gf.storage.cleanup.open").gauge().value()).isEqualTo(3.0);
        assertThat(registry.get("edms.gf.storage.cleanup.failed").gauge().value()).isZero();
        assertThat(registry.get("edms.gf.storage.cleanup.oldest.open.age").gauge().value()).isEqualTo(10.0);
        assertThat(registry.get("edms.gf.storage.cleanup.last.completed").gauge().value()).isEqualTo(1.793e9);
        assertThat(output).doesNotContain(GovernmentFileStorageCleanupWorker.MARKER_BACKLOG);

        when(cleanups.signals()).thenReturn(new Signals(5, 2, 7200, 1_793_000_000L));
        worker.refreshSignals();
        worker.refreshSignals();
        assertThat(registry.get("edms.gf.storage.cleanup.failed").gauge().value()).isEqualTo(2.0);
        assertThat(output.getAll().split(GovernmentFileStorageCleanupWorker.MARKER_BACKLOG, -1))
                .as("one backlog line per signal-log-interval").hasSize(2);
        assertThat(output).contains("open=5 failed=2 oldestOpenAgeSeconds=7200");
    }

    /** An old open cleanup alone (nothing FAILED) also raises the backlog marker. */
    @Test
    void anOldOpenCleanupRaisesTheBacklogMarker(CapturedOutput output) {
        start(1, 5);
        properties.setBacklogAlertAge(Duration.ofMinutes(30));
        when(cleanups.signals()).thenReturn(new Signals(1, 0, 1801, 0));
        worker.refreshSignals();
        assertThat(output).contains(GovernmentFileStorageCleanupWorker.MARKER_BACKLOG);
    }

    /** L5: the cutoff is now minus the retention, with the configured batch bounds. */
    @Test
    void retentionUsesTheConfiguredPeriodAndBounds() {
        properties.setRetention(Duration.ofDays(30));
        properties.setRetentionBatchSize(7);
        properties.setRetentionMaxBatches(3);
        start(1, 5);
        when(cleanups.purgeCompletedBefore(any(), eq(7), eq(3))).thenReturn(4);

        assertThat(worker.runRetention()).isEqualTo(4);

        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(cleanups).purgeCompletedBefore(cutoff.capture(), eq(7), eq(3));
        assertThat(cutoff.getValue()).isCloseTo(Instant.now().minus(Duration.ofDays(30)), within(5, ChronoUnit.SECONDS));
    }
}
