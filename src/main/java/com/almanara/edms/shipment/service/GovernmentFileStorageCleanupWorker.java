package com.almanara.edms.shipment.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.shipment.config.GovernmentFileStorageCleanupProperties;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupService.Signals;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * Runs the Government File storage cleanups (H1, H2, M3, L5) on threads of its own, never on the request thread and
 * never on the application's shared scheduler:
 * <ul>
 * <li>a bounded worker pool ({@code worker-threads}) fed by a bounded queue ({@code queue-capacity}); a cleanup that
 * does not fit stays in the database, due, and the next poll picks it up, so a full queue loses nothing;</li>
 * <li>one poller thread that, every {@code poll-interval}, reads at most the free queue space of due cleanups,
 * refreshes the operational signals and, every {@code retention-interval}, deletes old COMPLETED cleanups.</li>
 * </ul>
 * A request only hands ids over after its commit ({@link #dispatchAfterCommit}); the records are durable before, so a
 * restart, a stop, a crash or a full queue only delays them. Stopping waits up to {@code shutdown-timeout} for running
 * attempts, then interrupts them; their claims lapse and they are retried.
 * <p>
 * Signals (H2), per instance from the shared database: gauges {@code edms.gf.storage.cleanup.open|failed|
 * oldest.open.age|last.completed} and counter {@code edms.gf.storage.cleanup.deferred} in the meter registry (not
 * served while SEC-01 exposes no metrics endpoint), and the log markers {@value #MARKER_BACKLOG} (rate-limited),
 * {@value #MARKER_DEFERRED}, {@value #MARKER_POLL_ERROR} and {@value #MARKER_RETENTION}.
 */
@Slf4j
@Component
public class GovernmentFileStorageCleanupWorker implements SmartLifecycle {

    /** Cleanups FAILED, or one open longer than {@code backlog-alert-age}: operators must look (runbook). */
    public static final String MARKER_BACKLOG = "GF_STORAGE_CLEANUP_BACKLOG";
    /** The queue was full; the cleanups stay due in the database for the next poll. */
    public static final String MARKER_DEFERRED = "GF_STORAGE_CLEANUP_DEFERRED";
    /** A poll or retention run failed (for example the database was unavailable); the next one retries. */
    public static final String MARKER_POLL_ERROR = "GF_STORAGE_CLEANUP_POLL_ERROR";
    /** A retention run deleted old COMPLETED cleanups. */
    public static final String MARKER_RETENTION = "GF_STORAGE_CLEANUP_RETENTION";

    private final GovernmentFileStorageCleanupService cleanups;
    private final GovernmentFileStorageCleanupProperties properties;
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();
    private final AtomicLong open = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong oldestOpenAgeSeconds = new AtomicLong();
    private final AtomicLong lastCompletedEpochSecond = new AtomicLong();
    private final Counter deferredCounter;
    private final Object lifecycle = new Object();

    private volatile boolean running;
    private volatile Instant lastBacklogSignal = Instant.EPOCH;
    private ThreadPoolExecutor workers;
    private ScheduledExecutorService poller;

    public GovernmentFileStorageCleanupWorker(GovernmentFileStorageCleanupService cleanups,
            GovernmentFileStorageCleanupProperties properties, ObjectProvider<MeterRegistry> meterRegistry) {
        this.cleanups = cleanups;
        this.properties = properties;
        MeterRegistry registry = meterRegistry.getIfAvailable();
        if (registry != null) {
            Gauge.builder("edms.gf.storage.cleanup.open", open, AtomicLong::get)
                    .description("Open (PENDING or FAILED) Government File storage cleanups").register(registry);
            Gauge.builder("edms.gf.storage.cleanup.failed", failed, AtomicLong::get)
                    .description("FAILED Government File storage cleanups").register(registry);
            Gauge.builder("edms.gf.storage.cleanup.oldest.open.age", oldestOpenAgeSeconds, AtomicLong::get)
                    .baseUnit("seconds").description("Age of the oldest open Government File storage cleanup")
                    .register(registry);
            Gauge.builder("edms.gf.storage.cleanup.last.completed", lastCompletedEpochSecond, AtomicLong::get)
                    .baseUnit("seconds").description("Epoch second of the latest completed storage cleanup")
                    .register(registry);
            this.deferredCounter = Counter.builder("edms.gf.storage.cleanup.deferred")
                    .description("Storage cleanups left for the next poll because the worker queue was full")
                    .register(registry);
        } else {
            this.deferredCounter = null;
        }
    }

    // ==================== LIFECYCLE ====================

    @Override
    public void start() {
        synchronized (lifecycle) {
            if (running) {
                return;
            }
            workers = new ThreadPoolExecutor(properties.getWorkerThreads(), properties.getWorkerThreads(), 0,
                    TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(properties.getQueueCapacity()),
                    threads("gf-storage-cleanup-"), new ThreadPoolExecutor.AbortPolicy());
            poller = Executors.newSingleThreadScheduledExecutor(threads("gf-storage-cleanup-poller-"));
            poller.scheduleWithFixedDelay(this::pollQuietly, properties.getPollInitialDelay().toMillis(),
                    properties.getPollInterval().toMillis(), TimeUnit.MILLISECONDS);
            poller.scheduleWithFixedDelay(this::retentionQuietly, properties.getRetentionInitialDelay().toMillis(),
                    properties.getRetentionInterval().toMillis(), TimeUnit.MILLISECONDS);
            running = true;
            log.info("Government File storage cleanup worker started: {} thread(s), queue {}, poll every {}",
                    properties.getWorkerThreads(), properties.getQueueCapacity(), properties.getPollInterval());
        }
    }

    @Override
    public void stop() {
        synchronized (lifecycle) {
            if (!running) {
                return;
            }
            running = false;
            poller.shutdownNow();
            workers.shutdown();
            try {
                if (!workers.awaitTermination(properties.getShutdownTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                    List<Runnable> dropped = workers.shutdownNow();
                    log.warn("Government File storage cleanup worker stopped with {} queued and running cleanup(s) "
                            + "unfinished; they stay in the database and are retried", dropped.size()
                                    + workers.getActiveCount());
                    // F7: after the interrupt, only a short grace, so stop takes at most shutdown-timeout plus
                    // interrupt-grace; a thread still running then is abandoned and its claim lapses.
                    workers.awaitTermination(properties.getInterruptGrace().toMillis(), TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException e) {
                workers.shutdownNow();
                Thread.currentThread().interrupt();
            } finally {
                inFlight.clear();
            }
            log.info("Government File storage cleanup worker stopped");
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    // ==================== DISPATCH ====================

    /**
     * After the current transaction commits, hands the cleanups to the workers; the request does not wait for them.
     * Nothing happens on rollback (the records rolled back too). The callback touches no database.
     */
    public void dispatchAfterCommit(List<UUID> cleanupIds) {
        if (cleanupIds.isEmpty()) {
            return;
        }
        List<UUID> ids = List.copyOf(cleanupIds);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                dispatch(ids);
            }
        });
    }

    /**
     * Queues the cleanups without blocking; the number queued. One already queued or running is not queued again.
     * What does not fit, or arrives while the worker is stopped, stays due in the database for the next poll.
     */
    public int dispatch(Collection<UUID> cleanupIds) {
        int queued = 0;
        int deferred = 0;
        for (UUID id : cleanupIds) {
            if (!running) {
                deferred++;
                continue;
            }
            if (!inFlight.add(id)) {
                continue;
            }
            try {
                workers.execute(() -> run(id));
                queued++;
            } catch (RejectedExecutionException e) {
                inFlight.remove(id);
                deferred++;
            }
        }
        if (deferred > 0) {
            if (deferredCounter != null) {
                deferredCounter.increment(deferred);
            }
            log.warn("{} count={}: the cleanup worker queue is full or stopped; the cleanup(s) stay due in the "
                    + "database for the next poll", MARKER_DEFERRED, deferred);
        }
        return queued;
    }

    private void run(UUID cleanupId) {
        try {
            cleanups.attemptQuietly(cleanupId);
        } finally {
            inFlight.remove(cleanupId);
        }
    }

    // ==================== POLL, SIGNALS, RETENTION ====================

    /** One poll: queues due cleanups up to the free queue space, then refreshes the signals. The number queued. */
    public int pollNow() {
        int queued = 0;
        if (running) {
            int capacity = Math.min(properties.getBatchSize(), workers.getQueue().remainingCapacity());
            if (capacity > 0) {
                queued = dispatch(cleanups.dueIds(capacity));
            }
        }
        refreshSignals();
        return queued;
    }

    /** Reads the signals from the database into the gauges, and logs the backlog marker when it applies. */
    public Signals refreshSignals() {
        Signals signals = cleanups.signals();
        open.set(signals.open());
        failed.set(signals.failed());
        oldestOpenAgeSeconds.set(signals.oldestOpenAgeSeconds());
        lastCompletedEpochSecond.set(signals.lastCompletedEpochSecond());
        boolean backlog = signals.failed() > 0
                || signals.oldestOpenAgeSeconds() > properties.getBacklogAlertAge().toSeconds();
        Instant now = Instant.now();
        if (backlog && !now.isBefore(lastBacklogSignal.plus(properties.getSignalLogInterval()))) {
            lastBacklogSignal = now;
            log.warn("{} open={} failed={} oldestOpenAgeSeconds={} lastCompletedEpochSecond={}: storage cleanups "
                    + "need attention (runbook: government-file-storage-cleanup-runbook.md)", MARKER_BACKLOG,
                    signals.open(), signals.failed(), signals.oldestOpenAgeSeconds(),
                    signals.lastCompletedEpochSecond());
        }
        return signals;
    }

    /** One retention run (L5); the number of COMPLETED cleanups deleted. */
    public int runRetention() {
        Instant cutoff = Instant.now().minus(properties.getRetention());
        int deleted = cleanups.purgeCompletedBefore(cutoff, properties.getRetentionBatchSize(),
                properties.getRetentionMaxBatches());
        if (deleted > 0) {
            log.info("{} deleted={} completedBefore={}", MARKER_RETENTION, deleted, cutoff);
        }
        return deleted;
    }

    /**
     * Waits until no cleanup is queued or running; false on timeout. For a controlled shutdown and for tests: it does
     * not wait for cleanups that are not due yet.
     */
    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!inFlight.isEmpty()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            Thread.sleep(10);
        }
        return true;
    }

    private void pollQuietly() {
        try {
            pollNow();
        } catch (RuntimeException e) {
            log.error("{} errorType={}: the cleanup poll failed; the next poll retries", MARKER_POLL_ERROR,
                    e.getClass().getSimpleName());
            log.debug("Storage cleanup poll error", e);
        }
    }

    private void retentionQuietly() {
        try {
            runRetention();
        } catch (RuntimeException e) {
            log.error("{} errorType={}: the cleanup retention run failed; the next run retries", MARKER_POLL_ERROR,
                    e.getClass().getSimpleName());
            log.debug("Storage cleanup retention error", e);
        }
    }

    private static ThreadFactory threads(String prefix) {
        AtomicInteger number = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + number.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
