package com.almanara.edms.shipment.config;

import java.time.Duration;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

/**
 * Government File storage cleanup (V36, V38). Every queue, batch and lease is bounded, and every duration is positive
 * (F5; the two initial delays and the signal log interval may be zero); the leases are also checked against
 * the store's longest call at startup ({@code GovernmentFileStorageCleanupService}), so a write or delete that may
 * still be in flight is never treated as abandoned. Runbook:
 * specs/011-shipment-document-auto-generation/government-file-storage-cleanup-runbook.md.
 */
@Component
@Validated
@ConfigurationProperties(prefix = "app.government-files.storage-cleanup")
@Getter
@Setter
public class GovernmentFileStorageCleanupProperties {

    /** Threads that call the store for cleanups, separate from the application's shared scheduler (M3). */
    @Min(1)
    @Max(16)
    private int workerThreads = 2;

    /** Cleanups waiting for a worker; when full, a cleanup stays in the database for the next poll (H1). */
    @Min(1)
    @Max(10_000)
    private int queueCapacity = 500;

    /** Due cleanups the poller reads per poll (never more than the free queue space). */
    @Min(1)
    @Max(1_000)
    private int batchSize = 50;

    @NotNull
    @DurationMin(millis = 1)
    private Duration pollInterval = Duration.ofSeconds(60);

    @NotNull
    @DurationMin(nanos = 0)
    private Duration pollInitialDelay = Duration.ofSeconds(60);

    /**
     * How long after an upload intent is recorded its upload may still write the object; the intent is not cleaned
     * up before. Must exceed the store's longest call (app.r2.api-call-timeout) by at least a minute.
     */
    @NotNull
    @DurationMin(millis = 1)
    private Duration uploadLease = Duration.ofMinutes(5);

    /**
     * How long a worker's claim excludes other workers. Must exceed two store calls (a check and a delete) plus a
     * minute; a worker that has not finished by then has failed or hung, and its late result is discarded.
     */
    @NotNull
    @DurationMin(millis = 1)
    private Duration claimLease = Duration.ofMinutes(5);

    /** After a delete of an object an upload may have written, how long to wait before checking it is still gone. */
    @NotNull
    @DurationMin(millis = 1)
    private Duration verifyDelay = Duration.ofMinutes(10);

    @NotNull
    @DurationMin(millis = 1)
    private Duration firstRetry = Duration.ofMinutes(1);

    @NotNull
    @DurationMin(millis = 1)
    private Duration maxRetry = Duration.ofHours(6);

    /** How long stopping waits for running cleanups before interrupting them (their claims then lapse). */
    @NotNull
    @DurationMin(millis = 1)
    private Duration shutdownTimeout = Duration.ofSeconds(30);

    /**
     * After the interrupt, how long stopping still waits for the cleanup threads; stop therefore takes at most
     * shutdown-timeout plus this (F7). The container's stop grace period must cover the whole application shutdown.
     */
    @NotNull
    @DurationMin(millis = 1)
    private Duration interruptGrace = Duration.ofSeconds(5);

    /**
     * COMPLETED cleanups older than this are deleted (L5). Operational default; a legal or contractual period, if
     * one applies, needs owner/counsel confirmation. Audit rows are never deleted by this job.
     */
    @NotNull
    @DurationMin(millis = 1)
    private Duration retention = Duration.ofDays(180);

    @NotNull
    @DurationMin(millis = 1)
    private Duration retentionInterval = Duration.ofHours(1);

    @NotNull
    @DurationMin(nanos = 0)
    private Duration retentionInitialDelay = Duration.ofMinutes(10);

    @Min(1)
    @Max(10_000)
    private int retentionBatchSize = 500;

    /** Batches per retention run, so one run stays short; the rest waits for the next run. */
    @Min(1)
    @Max(1_000)
    private int retentionMaxBatches = 20;

    /** The backlog signal fires when a cleanup has been open longer than this, or any cleanup FAILED. */
    @NotNull
    @DurationMin(millis = 1)
    private Duration backlogAlertAge = Duration.ofHours(1);

    /** At most one backlog log line per this interval while the condition holds; zero logs at every poll. */
    @NotNull
    @DurationMin(nanos = 0)
    private Duration signalLogInterval = Duration.ofMinutes(15);

    /** The retry backoff starts at {@code firstRetry} and is capped by {@code maxRetry}, so the cap cannot be lower. */
    @AssertTrue(message = "max-retry must be at least first-retry")
    public boolean isMaxRetryAtLeastFirstRetry() {
        return firstRetry == null || maxRetry == null || maxRetry.compareTo(firstRetry) >= 0;
    }
}
