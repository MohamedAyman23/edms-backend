package com.almanara.edms.document.engine.service;

import java.util.Optional;
import java.util.concurrent.Semaphore;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Bounds the bulk requests (bulk generation and retry-all, spec 011 DEC-08b) one instance runs at a time. Each runs
 * up to 50 item transactions one after another, each holding a pool connection, so without a bound a burst of bulk
 * requests could take the whole pool from all other traffic. A request that finds no free permit is refused at once
 * (no waiting thread) and the client is told to retry later.
 */
@Component
public class BulkRequestLimiter {

    /** Seconds a refused client is told to wait ({@code Retry-After}). */
    public static final int RETRY_AFTER_SECONDS = 5;

    /** Held while one bulk request runs; closing it returns the permit. */
    public interface Permit extends AutoCloseable {
        @Override
        void close();
    }

    private final Semaphore permits;

    public BulkRequestLimiter(@Value("${app.bulk.max-concurrent-requests:4}") int maxConcurrentRequests) {
        if (maxConcurrentRequests < 1) {
            throw new IllegalArgumentException("app.bulk.max-concurrent-requests must be at least 1");
        }
        this.permits = new Semaphore(maxConcurrentRequests);
    }

    /** A permit when one is free now, else empty; never waits. */
    public Optional<Permit> tryAcquire() {
        if (!permits.tryAcquire()) {
            return Optional.empty();
        }
        return Optional.of(new Permit() {
            private boolean closed;

            @Override
            public synchronized void close() {
                if (!closed) {
                    closed = true;
                    permits.release();
                }
            }
        });
    }

    int availablePermits() {
        return permits.availablePermits();
    }
}
