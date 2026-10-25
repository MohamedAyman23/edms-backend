package com.almanara.edms.common.outbox.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * Outbox backlog gauges. A scrape never touches the database: a scheduled sample stores the PENDING count and the
 * oldest PENDING creation time, and the age is computed at scrape time from that time. Both read NaN until the first
 * sample and after a failed one, so a stale value is never shown as current. Every instance reports the same
 * table-wide values (aggregate with max, not sum).
 */
@Slf4j
@Component
public class OutboxMetrics {

    public static final String PENDING = "edms.outbox.pending";
    public static final String OLDEST_PENDING_AGE = "edms.outbox.pending.oldest.age";

    private final OutboxRepository outboxRepository;
    private final Clock clock;

    private volatile Sample sample;

    /** The last sample; {@code oldest} is null when nothing is PENDING. */
    private record Sample(long pending, Instant oldest) {
    }

    @Autowired
    public OutboxMetrics(OutboxRepository outboxRepository, MeterRegistry registry) {
        this(outboxRepository, registry, Clock.systemUTC());
    }

    OutboxMetrics(OutboxRepository outboxRepository, MeterRegistry registry, Clock clock) {
        this.outboxRepository = outboxRepository;
        this.clock = clock;
        Gauge.builder(PENDING, this, OutboxMetrics::pending)
                .description("Outbox messages waiting to be published (PENDING), at the last sample")
                .strongReference(true)
                .register(registry);
        Gauge.builder(OLDEST_PENDING_AGE, this, OutboxMetrics::oldestPendingAgeSeconds)
                .description("Age of the oldest PENDING outbox message; 0 when none")
                .baseUnit("seconds")
                .strongReference(true)
                .register(registry);
    }

    @Scheduled(fixedDelayString = "${app.metrics.outbox.sample-interval-ms:30000}")
    public void sample() {
        try {
            long pending = outboxRepository.countByStatus(OutboxMessage.Status.PENDING);
            Instant oldest = outboxRepository.findOldestPendingCreatedAt().orElse(null);
            sample = new Sample(pending, oldest);
        } catch (RuntimeException e) {
            sample = null;
            log.warn("Outbox metrics sample failed: {}", e.getClass().getSimpleName());
        }
    }

    double pending() {
        Sample current = sample;
        return current == null ? Double.NaN : current.pending();
    }

    double oldestPendingAgeSeconds() {
        Sample current = sample;
        if (current == null) {
            return Double.NaN;
        }
        if (current.oldest() == null) {
            return 0;
        }
        return Math.max(0, Duration.between(current.oldest(), clock.instant()).toMillis() / 1000.0);
    }
}
