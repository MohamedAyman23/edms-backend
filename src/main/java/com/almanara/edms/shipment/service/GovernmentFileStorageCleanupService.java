package com.almanara.edms.shipment.service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.config.GovernmentFileStorageCleanupProperties;
import com.almanara.edms.shipment.entity.GovernmentFileStorageCleanup;
import com.almanara.edms.shipment.entity.GovernmentFileStorageCleanup.Outcome;
import com.almanara.edms.shipment.entity.GovernmentFileStorageCleanup.Reason;
import com.almanara.edms.shipment.entity.GovernmentFileStorageCleanup.Status;
import com.almanara.edms.shipment.repository.GovernmentFileRepository;
import com.almanara.edms.shipment.repository.GovernmentFileStorageCleanupRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Durable deletion of Government File storage objects (V36, V38): the state machine. The cleanup worker
 * ({@link GovernmentFileStorageCleanupWorker}) decides when an attempt runs; this class decides what it does.
 * <p>
 * Records: a purge records each object in its own transaction ({@link #record}), so the record exists exactly when
 * the purge committed. An upload records an intent before it writes ({@link #recordUploadIntent}) and removes it in
 * the transaction that commits the file row ({@link #completeUploadIntent}); an intent left behind is due when its
 * upload lease ends, after which no write of that upload can still be in flight.
 * <p>
 * An attempt ({@link #attempt}) never holds a transaction or a connection while it calls the store: it claims the
 * cleanup in a short transaction (SKIP LOCKED, due-time recheck, token, claim lease), calls the store, then records the
 * result only if it still holds the claim. An object a government file row references is never deleted. An object an
 * upload may have written is deleted, then checked again after {@code verify-delay}, and deleted again if a late write
 * brought it back; it is completed only once found gone. Every attempt is audited ({@value #AUDIT_ENTITY}) without
 * storage key or file name; log lines carry stable markers ({@code GF_STORAGE_CLEANUP_*}) and ids only.
 */
@Slf4j
@Service
public class GovernmentFileStorageCleanupService {

    static final String AUDIT_ENTITY = "GovernmentFileStorageCleanup";
    private static final int MAX_ERROR_LENGTH = 1000;

    /** An attempt failed at the store; the cleanup stays open and is retried after its backoff. */
    public static final String MARKER_FAILED = "GF_STORAGE_CLEANUP_FAILED";
    /** An object was found again after a confirmed delete (a late write) and deleted again. */
    public static final String MARKER_LATE_OBJECT = "GF_STORAGE_CLEANUP_LATE_OBJECT";
    /** A worker finished after its claim lease; its result was discarded and the cleanup is retried. */
    public static final String MARKER_CLAIM_LAPSED = "GF_STORAGE_CLEANUP_CLAIM_LAPSED";
    /** An upload finished after the cleanup took over its intent; the upload was refused. */
    public static final String MARKER_UPLOAD_FENCED = "GF_STORAGE_CLEANUP_UPLOAD_FENCED";
    /** A government file row still references the object; it was kept and the cleanup completed. */
    public static final String MARKER_KEPT = "GF_STORAGE_CLEANUP_KEPT_REFERENCED";
    /** An attempt could not run at all (for example the database was unavailable); it stays open. */
    public static final String MARKER_ERROR = "GF_STORAGE_CLEANUP_ERROR";

    private final GovernmentFileStorageCleanupRepository repository;
    private final GovernmentFileRepository governmentFileRepository;
    private final FileStorageService fileStorageService;
    private final AuditLogService auditLogService;
    private final GovernmentFileStorageCleanupProperties properties;
    private final TransactionTemplate transaction;

    public GovernmentFileStorageCleanupService(GovernmentFileStorageCleanupRepository repository,
            GovernmentFileRepository governmentFileRepository, FileStorageService fileStorageService,
            AuditLogService auditLogService, PlatformTransactionManager transactionManager,
            GovernmentFileStorageCleanupProperties properties) {
        this.repository = repository;
        this.governmentFileRepository = governmentFileRepository;
        this.fileStorageService = fileStorageService;
        this.auditLogService = auditLogService;
        this.properties = properties;
        // REQUIRED, and every caller is checked to run without a transaction: never a second connection (M2)
        this.transaction = new TransactionTemplate(transactionManager);
        checkLeases(properties, maxCallDuration(fileStorageService));
    }

    /** The spare time every lease keeps beyond the store's longest call. */
    static final Duration LEASE_MARGIN = Duration.ofMinutes(1);

    /** The upload's intent, and the latest moment its object write may start (later, it would outlive the lease). */
    public record UploadIntent(UUID id, Instant writeDeadline) {
    }

    /** Open and FAILED counts, oldest open age in seconds, epoch second of the latest completion (0 if none). */
    public record Signals(long open, long failed, long oldestOpenAgeSeconds, long lastCompletedEpochSecond) {
    }

    // ==================== RECORDS ====================

    /** Records an object to delete in the caller's transaction: rolled back with it, or committed with it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID record(String storageKey, UUID governmentFileId, UUID shipmentId, Reason reason) {
        return repository.save(newCleanup(storageKey, governmentFileId, shipmentId, reason, Instant.now())).getId();
    }

    /**
     * M1: records the key an upload is about to write, committed before the write, due when the upload lease ends.
     * Throws if it cannot be recorded; the upload must then not write anything. F8: the write deadline leaves
     * {@link #LEASE_MARGIN} between the end of the longest write and the lease end, for the commit step, pauses and
     * clock skew; the startup check guarantees the deadline is never before the intent was recorded.
     */
    public UploadIntent recordUploadIntent(String storageKey, UUID shipmentId) {
        requireNoTransaction("recordUploadIntent");
        Instant due = Instant.now().plus(properties.getUploadLease());
        UUID id = transaction.execute(status -> repository.save(
                newCleanup(storageKey, null, shipmentId, Reason.UPLOAD_INTENT, due)).getId());
        return new UploadIntent(id, due.minus(maxCallDuration(fileStorageService)).minus(LEASE_MARGIN));
    }

    /**
     * The fence of an upload's commit, in the transaction that writes the file row: removes the intent if no worker
     * has claimed it yet. A worker that claimed it first may already have deleted the object, so the upload is
     * refused (the caller's transaction rolls back) and the worker finishes the cleanup. The row lock orders the two.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void completeUploadIntent(UUID intentId) {
        GovernmentFileStorageCleanup intent = repository.lockById(intentId).orElse(null);
        if (intent == null || intent.getReason() != Reason.UPLOAD_INTENT || intent.getStatus() != Status.PENDING
                || intent.getAttempts() > 0 || intent.getClaimToken() != null) {
            log.warn("{} cleanupId={}: the upload finished after the storage cleanup took over its object; refused",
                    MARKER_UPLOAD_FENCED, intentId);
            throw new ConflictException("The upload took too long to complete and was discarded. Please upload the "
                    + "file again.");
        }
        repository.delete(intent);
    }

    /**
     * The upload failed after its object write returned: no write of it is still in flight, so its intent is due now
     * instead of at the end of the lease. True if it was moved (an intent the commit removed, or a worker took, is
     * left alone).
     */
    public boolean makeUploadDue(UUID intentId) {
        requireNoTransaction("makeUploadDue");
        Integer moved = transaction.execute(status -> repository.makeDue(intentId, Instant.now()));
        return moved != null && moved == 1;
    }

    // ==================== ATTEMPTS ====================

    /** Ids of open cleanups that are due, oldest first, at most {@code limit}. */
    public List<UUID> dueIds(int limit) {
        return repository.findDueIds(Instant.now(), limit);
    }

    /** Runs every due cleanup (one batch) on the calling thread; for operators and tests. The number completed. */
    public int retryDue() {
        requireNoTransaction("retryDue");
        int completed = 0;
        for (UUID id : dueIds(properties.getBatchSize())) {
            if (attemptQuietly(id)) {
                completed++;
            }
        }
        return completed;
    }

    /** {@link #attempt}, but never throws: false when the attempt could not run (logged, the cleanup stays open). */
    public boolean attemptQuietly(UUID cleanupId) {
        try {
            return attempt(cleanupId);
        } catch (RuntimeException e) {
            log.error("{} cleanupId={} errorType={}: the attempt could not run; the cleanup stays open", MARKER_ERROR,
                    cleanupId, e.getClass().getSimpleName());
            log.debug("Storage cleanup {} attempt error", cleanupId, e);
            return false;
        }
    }

    /**
     * One attempt; true when the cleanup is complete afterwards. A cleanup another transaction holds, one not due
     * (backoff, claim lease, verification delay), or one whose claim lapsed while the store was called is not
     * changed (false); a completed one is not attempted again (true). Must run without a transaction.
     */
    public boolean attempt(UUID cleanupId) {
        requireNoTransaction("attempt");
        Claim claim = transaction.execute(status -> claim(cleanupId));
        if (claim.finished()) {
            return claim.completed();
        }
        StoreResult result = callStore(claim);
        return Boolean.TRUE.equals(transaction.execute(status -> recordResult(claim, result)));
    }

    private Claim claim(UUID cleanupId) {
        Instant now = Instant.now();
        Optional<GovernmentFileStorageCleanup> open = repository.lockOpen(cleanupId, now);
        if (open.isEmpty()) {
            boolean completed = repository.findById(cleanupId).map(c -> c.getStatus() == Status.COMPLETED)
                    .orElse(false);
            return Claim.done(completed);
        }
        GovernmentFileStorageCleanup cleanup = open.get();
        cleanup.setAttempts(cleanup.getAttempts() + 1);
        cleanup.setLastAttemptAt(now);
        cleanup.setClaimToken(null);

        // checked under the row lock; no row can take up the key afterwards: purged rows are gone, and an upload's
        // commit is fenced off by the attempt count set here
        if (governmentFileRepository.existsByStorageKey(cleanup.getStorageKey())) {
            complete(cleanup, Outcome.STILL_REFERENCED, now);
            audit(cleanup, "STORAGE_CLEANUP_SKIPPED", null);
            log.warn("{} cleanupId={} reason={}: a government file still references the object; it was kept",
                    MARKER_KEPT, cleanup.getId(), cleanup.getReason());
            return Claim.done(true);
        }
        UUID token = UUID.randomUUID();
        cleanup.setClaimToken(token);
        cleanup.setNextAttemptAt(now.plus(properties.getClaimLease()));
        boolean verify = cleanup.getReason().isUpload() && cleanup.getDeletedAt() != null;
        return new Claim(cleanup.getId(), token, cleanup.getStorageKey(), verify, false, false);
    }

    /** Without a transaction: an R2 call may take up to {@code app.r2.api-call-timeout}. */
    private StoreResult callStore(Claim claim) {
        try {
            if (claim.verify()) {
                if (!fileStorageService.fileExists(claim.storageKey())) {
                    return new StoreResult(StoreOutcome.GONE, null);
                }
                fileStorageService.deleteFile(claim.storageKey());
                return new StoreResult(StoreOutcome.LATE_OBJECT_DELETED, null);
            }
            fileStorageService.deleteFile(claim.storageKey());
            return new StoreResult(StoreOutcome.DELETED, null);
        } catch (RuntimeException e) {
            return new StoreResult(StoreOutcome.FAILED, e);
        }
    }

    private boolean recordResult(Claim claim, StoreResult result) {
        Instant now = Instant.now();
        GovernmentFileStorageCleanup cleanup = repository.lockById(claim.id()).orElse(null);
        if (cleanup == null || !claim.token().equals(cleanup.getClaimToken())) {
            log.warn("{} cleanupId={} outcome={}: the claim lapsed before the attempt finished; the result is "
                    + "discarded and the cleanup is retried", MARKER_CLAIM_LAPSED, claim.id(), result.outcome());
            return false;
        }
        cleanup.setClaimToken(null);
        switch (result.outcome()) {
            case FAILED -> {
                RuntimeException e = result.error();
                cleanup.setStatus(Status.FAILED);
                cleanup.setLastError(truncate(e.getClass().getSimpleName() + ": " + e.getMessage()));
                cleanup.setNextAttemptAt(now.plus(backoff(cleanup.getAttempts())));
                audit(cleanup, "STORAGE_CLEANUP_FAILED", e.getClass().getSimpleName());
                log.error("{} cleanupId={} reason={} attempt={} errorType={} nextAttemptAt={}", MARKER_FAILED,
                        cleanup.getId(), cleanup.getReason(), cleanup.getAttempts(), e.getClass().getSimpleName(),
                        cleanup.getNextAttemptAt());
                log.debug("Storage cleanup {} failure", cleanup.getId(), e);
                return false;
            }
            case DELETED -> {
                cleanup.setDeletedAt(now);
                if (cleanup.getReason().isUpload()) {
                    awaitVerification(cleanup, now);
                    audit(cleanup, "STORAGE_CLEANUP_DELETED", null);
                    log.info("Storage cleanup {} ({}): object deleted, verified gone after {}", cleanup.getId(),
                            cleanup.getReason(), cleanup.getNextAttemptAt());
                    return false;
                }
                complete(cleanup, Outcome.DELETED, now);
                audit(cleanup, "STORAGE_CLEANUP_COMPLETED", null);
                log.info("Storage cleanup {} ({}): object deleted", cleanup.getId(), cleanup.getReason());
                return true;
            }
            case LATE_OBJECT_DELETED -> {
                cleanup.setDeletedAt(now);
                cleanup.setLateObjects(cleanup.getLateObjects() + 1);
                awaitVerification(cleanup, now);
                audit(cleanup, "STORAGE_CLEANUP_LATE_OBJECT", null);
                log.warn("{} cleanupId={} reason={} lateObjects={}: the object was written again after its delete "
                        + "and was deleted again; verified again after {}", MARKER_LATE_OBJECT, cleanup.getId(),
                        cleanup.getReason(), cleanup.getLateObjects(), cleanup.getNextAttemptAt());
                return false;
            }
            case GONE -> {
                complete(cleanup, Outcome.DELETED, now);
                audit(cleanup, "STORAGE_CLEANUP_COMPLETED", null);
                log.info("Storage cleanup {} ({}): object verified gone", cleanup.getId(), cleanup.getReason());
                return true;
            }
            default -> throw new IllegalStateException("Unknown store outcome " + result.outcome());
        }
    }

    private void awaitVerification(GovernmentFileStorageCleanup cleanup, Instant now) {
        cleanup.setStatus(Status.PENDING);
        cleanup.setLastError(null);
        cleanup.setNextAttemptAt(now.plus(properties.getVerifyDelay()));
    }

    // ==================== SIGNALS AND RETENTION ====================

    public Signals signals() {
        Object[] row = repository.signals().get(0);
        return new Signals(number(row[0]), number(row[1]), number(row[2]), number(row[3]));
    }

    /**
     * Retention (L5): deletes COMPLETED cleanups that completed before {@code cutoff}, in bounded batches, each in its
     * own transaction; open cleanups and audit rows are never touched. The number deleted.
     */
    public int purgeCompletedBefore(Instant cutoff, int batchSize, int maxBatches) {
        requireNoTransaction("purgeCompletedBefore");
        int total = 0;
        for (int batch = 0; batch < maxBatches; batch++) {
            Integer deleted = transaction.execute(status -> repository.deleteCompletedBefore(cutoff, batchSize));
            int count = deleted == null ? 0 : deleted;
            total += count;
            if (count < batchSize) {
                break;
            }
        }
        return total;
    }

    // ==================== HELPERS ====================

    private static GovernmentFileStorageCleanup newCleanup(String storageKey, UUID governmentFileId, UUID shipmentId,
            Reason reason, Instant due) {
        GovernmentFileStorageCleanup cleanup = new GovernmentFileStorageCleanup();
        cleanup.setStorageKey(storageKey);
        cleanup.setGovernmentFileId(governmentFileId);
        cleanup.setShipmentId(shipmentId);
        cleanup.setReason(reason);
        cleanup.setStatus(Status.PENDING);
        cleanup.setNextAttemptAt(due);
        return cleanup;
    }

    private static void complete(GovernmentFileStorageCleanup cleanup, Outcome outcome, Instant now) {
        cleanup.setStatus(Status.COMPLETED);
        cleanup.setOutcome(outcome);
        cleanup.setCompletedAt(now);
        cleanup.setLastError(null);
        cleanup.setClaimToken(null);
    }

    /** No storage key, file name or content: the cleanup id leads to the key for an operator who needs it. */
    private void audit(GovernmentFileStorageCleanup cleanup, String action, String errorType) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("cleanupId", cleanup.getId());
        details.put("shipmentId", cleanup.getShipmentId());
        details.put("governmentFileId", cleanup.getGovernmentFileId());
        details.put("reason", cleanup.getReason());
        details.put("attempt", cleanup.getAttempts());
        details.put("status", cleanup.getStatus());
        details.put("outcome", cleanup.getOutcome());
        if (cleanup.getLateObjects() > 0) {
            details.put("lateObjects", cleanup.getLateObjects());
        }
        if (errorType != null) {
            details.put("errorType", errorType);
        }
        if (cleanup.getStatus() != Status.COMPLETED) {
            details.put("nextAttemptAt", cleanup.getNextAttemptAt());
        }
        auditLogService.logAction(AUDIT_ENTITY, cleanup.getId().toString(), action, null, details);
    }

    Duration backoff(int attempts) {
        return backoff(attempts, properties.getFirstRetry(), properties.getMaxRetry());
    }

    static Duration backoff(int attempts, Duration first, Duration max) {
        Duration delay = first.multipliedBy(1L << Math.min(Math.max(attempts - 1, 0), 20));
        return delay.compareTo(max) > 0 ? max : delay;
    }

    /**
     * Startup check: an upload intent must outlive its write, and a claim must outlive a check plus a delete, each
     * with a minute to spare, or a write or delete still in flight could be taken for abandoned.
     */
    static void checkLeases(GovernmentFileStorageCleanupProperties properties, Duration maxCall) {
        Duration margin = LEASE_MARGIN;
        if (properties.getUploadLease().compareTo(maxCall.plus(margin)) < 0) {
            throw new IllegalStateException("app.government-files.storage-cleanup.upload-lease ("
                    + properties.getUploadLease() + ") must be at least the store's longest call (" + maxCall
                    + ", app.r2.api-call-timeout) plus one minute");
        }
        if (properties.getClaimLease().compareTo(maxCall.multipliedBy(2).plus(margin)) < 0) {
            throw new IllegalStateException("app.government-files.storage-cleanup.claim-lease ("
                    + properties.getClaimLease() + ") must be at least two of the store's longest calls (" + maxCall
                    + ", app.r2.api-call-timeout) plus one minute");
        }
        if (properties.getVerifyDelay().compareTo(maxCall.plus(margin)) < 0) {
            throw new IllegalStateException("app.government-files.storage-cleanup.verify-delay ("
                    + properties.getVerifyDelay() + ") must be at least the store's longest call (" + maxCall
                    + ") plus one minute");
        }
    }

    private static Duration maxCallDuration(FileStorageService store) {
        Duration duration = store.maxCallDuration();
        return duration == null ? Duration.ZERO : duration;
    }

    private static void requireNoTransaction(String operation) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("GovernmentFileStorageCleanupService." + operation
                    + " must run without a transaction: it opens its own short ones and never nests them");
        }
    }

    private static long number(Object value) {
        return value == null ? 0 : ((Number) value).longValue();
    }

    private static String truncate(String message) {
        return message.length() <= MAX_ERROR_LENGTH ? message : message.substring(0, MAX_ERROR_LENGTH);
    }

    private enum StoreOutcome {
        DELETED, LATE_OBJECT_DELETED, GONE, FAILED
    }

    private record StoreResult(StoreOutcome outcome, RuntimeException error) {
    }

    /** A held claim, or a cleanup that needed no store call ({@code finished}: completed or not attempted). */
    private record Claim(UUID id, UUID token, String storageKey, boolean verify, boolean finished, boolean completed) {
        static Claim done(boolean completed) {
            return new Claim(null, null, null, false, true, completed);
        }
    }
}
