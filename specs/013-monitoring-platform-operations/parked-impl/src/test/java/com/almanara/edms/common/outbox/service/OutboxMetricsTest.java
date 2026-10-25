package com.almanara.edms.common.outbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Outbox backlog gauges: values come from the last sample, never from a database call at scrape time. */
class OutboxMetricsTest {

    private static final Instant NOW = Instant.parse("2026-10-22T10:00:00Z");

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OutboxRepository repository = mock(OutboxRepository.class);
    private final OutboxMetrics metrics = new OutboxMetrics(repository, registry, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void bothGaugesAreNaNBeforeTheFirstSampleAndAScrapeDoesNotQueryTheDatabase() {
        assertThat(pending()).isNaN();
        assertThat(oldestAge()).isNaN();
        verifyNoInteractions(repository);
    }

    @Test
    void aSampleGivesThePendingCountAndTheOldestAgeInSeconds() {
        when(repository.countByStatus(OutboxMessage.Status.PENDING)).thenReturn(3L);
        when(repository.findOldestPendingCreatedAt()).thenReturn(Optional.of(NOW.minusSeconds(90)));

        metrics.sample();

        assertThat(pending()).isEqualTo(3);
        assertThat(oldestAge()).isEqualTo(90);
        assertThat(registry.get(OutboxMetrics.OLDEST_PENDING_AGE).gauge().getId().getBaseUnit()).isEqualTo("seconds");
    }

    @Test
    void anEmptyBacklogReadsZero() {
        when(repository.countByStatus(OutboxMessage.Status.PENDING)).thenReturn(0L);
        when(repository.findOldestPendingCreatedAt()).thenReturn(Optional.empty());

        metrics.sample();

        assertThat(pending()).isZero();
        assertThat(oldestAge()).isZero();
    }

    @Test
    void aFailedSampleReadsNaNInsteadOfAStaleValue() {
        when(repository.countByStatus(OutboxMessage.Status.PENDING)).thenReturn(3L);
        when(repository.findOldestPendingCreatedAt()).thenReturn(Optional.of(NOW.minusSeconds(90)));
        metrics.sample();

        when(repository.countByStatus(OutboxMessage.Status.PENDING))
                .thenThrow(new DataAccessResourceFailureException("database down"));
        metrics.sample();

        assertThat(pending()).isNaN();
        assertThat(oldestAge()).isNaN();
    }

    @Test
    void theGaugesCarryNoTags() {
        assertThat(registry.get(OutboxMetrics.PENDING).gauge().getId().getTags()).isEmpty();
        assertThat(registry.get(OutboxMetrics.OLDEST_PENDING_AGE).gauge().getId().getTags()).isEmpty();
    }

    private double pending() {
        return registry.get(OutboxMetrics.PENDING).gauge().value();
    }

    private double oldestAge() {
        return registry.get(OutboxMetrics.OLDEST_PENDING_AGE).gauge().value();
    }
}
