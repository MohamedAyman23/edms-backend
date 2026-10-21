package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** DEC-08b: the per-instance bound on concurrent bulk requests, and the executor's timeout validation. */
class BulkRequestLimiterTest {

    @Test
    void permitsUpToTheLimitThenRefusesWithoutWaitingAndAClosedPermitIsReusable() {
        BulkRequestLimiter limiter = new BulkRequestLimiter(2);
        Optional<BulkRequestLimiter.Permit> a = limiter.tryAcquire();
        Optional<BulkRequestLimiter.Permit> b = limiter.tryAcquire();
        assertThat(a).isPresent();
        assertThat(b).isPresent();

        long started = System.nanoTime();
        assertThat(limiter.tryAcquire()).isEmpty();
        assertThat((System.nanoTime() - started) / 1_000_000).as("fail fast, no wait").isLessThan(500);

        a.get().close();
        a.get().close(); // closing twice returns one permit only
        assertThat(limiter.availablePermits()).isEqualTo(1);
        assertThat(limiter.tryAcquire()).isPresent();
        assertThat(limiter.tryAcquire()).isEmpty();
    }

    @Test
    void aPermitIsReturnedWhenTheGuardedWorkThrows() {
        BulkRequestLimiter limiter = new BulkRequestLimiter(1);
        assertThatThrownBy(() -> {
            try (BulkRequestLimiter.Permit held = limiter.tryAcquire().orElseThrow()) {
                throw new IllegalStateException("boom");
            }
        }).isInstanceOf(IllegalStateException.class);
        assertThat(limiter.availablePermits()).isEqualTo(1);
    }

    @Test
    void concurrentRequestsNeverHoldMoreThanTheLimit() throws Exception {
        BulkRequestLimiter limiter = new BulkRequestLimiter(3);
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        AtomicInteger refused = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            for (int i = 0; i < 16; i++) {
                pool.execute(() -> {
                    try {
                        start.await();
                        for (int round = 0; round < 200; round++) {
                            Optional<BulkRequestLimiter.Permit> permit = limiter.tryAcquire();
                            if (permit.isEmpty()) {
                                refused.incrementAndGet();
                                continue;
                            }
                            try (BulkRequestLimiter.Permit held = permit.get()) {
                                maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
                                Thread.onSpinWait();
                                running.decrementAndGet();
                            }
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }
        assertThat(maxRunning.get()).isBetween(1, 3);
        assertThat(limiter.availablePermits()).isEqualTo(3);
    }

    @Test
    void aLimitBelowOneIsRefusedAtStartup() {
        assertThatThrownBy(() -> new BulkRequestLimiter(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theExecutorRefusesItemTimeoutsBelowOneMillisecond() {
        ShipmentBulkItemExecutor executor = new ShipmentBulkItemExecutor(null, null, null, null, null, null, null,
                null, null, null, null, null);
        ReflectionTestUtils.setField(executor, "itemLockTimeoutMs", 5000);
        ReflectionTestUtils.setField(executor, "itemStatementTimeoutMs", 15000);
        executor.checkTimeouts();

        ReflectionTestUtils.setField(executor, "itemLockTimeoutMs", 0); // 0 would disable PostgreSQL's lock_timeout
        assertThatThrownBy(executor::checkTimeouts).isInstanceOf(IllegalStateException.class);
        ReflectionTestUtils.setField(executor, "itemLockTimeoutMs", 5000);
        ReflectionTestUtils.setField(executor, "itemStatementTimeoutMs", 0);
        assertThatThrownBy(executor::checkTimeouts).isInstanceOf(IllegalStateException.class);
        ReflectionTestUtils.setField(executor, "itemStatementTimeoutMs", 5000); // equal to the lock bound
        assertThatThrownBy(executor::checkTimeouts).isInstanceOf(IllegalStateException.class);
        ReflectionTestUtils.setField(executor, "itemStatementTimeoutMs", 4000); // below it
        assertThatThrownBy(executor::checkTimeouts).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aDirectlyBuiltExecutorHasTheDefaultBounds() {
        ShipmentBulkItemExecutor executor = new ShipmentBulkItemExecutor(null, null, null, null, null, null, null,
                null, null, null, null, null);
        assertThat(ReflectionTestUtils.getField(executor, "itemLockTimeoutMs")).isEqualTo(5000);
        assertThat(ReflectionTestUtils.getField(executor, "itemStatementTimeoutMs")).isEqualTo(15000);
        executor.checkTimeouts();
    }
}
