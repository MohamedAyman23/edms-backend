package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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

/**
 * The cleanup state machine without a database (GovernmentFileLifecycleIT and GovernmentFileStorageCleanupResilienceIT
 * run it on PostgreSQL). The repository mock honours the SQL contracts: lockOpen returns the row only while it is open
 * and due, lockById always returns it.
 */
@ExtendWith(OutputCaptureExtension.class)
class GovernmentFileStorageCleanupServiceTest {

    private static final String KEY = "shipments/gov-files/s/pdf/secret-name_k.pdf";

    private final GovernmentFileStorageCleanupRepository repository = mock(GovernmentFileStorageCleanupRepository.class);
    private final GovernmentFileRepository files = mock(GovernmentFileRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final GovernmentFileStorageCleanupProperties properties = new GovernmentFileStorageCleanupProperties();
    private GovernmentFileStorageCleanupService service;
    private GovernmentFileStorageCleanup cleanup;

    @BeforeEach
    void setUp() {
        when(storage.maxCallDuration()).thenReturn(Duration.ofSeconds(120));
        service = new GovernmentFileStorageCleanupService(repository, files, storage, audit, transactions, properties);
        cleanup = new GovernmentFileStorageCleanup();
        cleanup.setId(UUID.randomUUID());
        cleanup.setStorageKey(KEY);
        cleanup.setGovernmentFileId(UUID.randomUUID());
        cleanup.setShipmentId(UUID.randomUUID());
        cleanup.setReason(Reason.SHIPMENT_PURGE);
        cleanup.setNextAttemptAt(Instant.now());
        when(repository.lockOpen(eq(cleanup.getId()), any())).thenAnswer(inv -> {
            Instant now = inv.getArgument(1);
            return cleanup.getStatus() == Status.COMPLETED || cleanup.getNextAttemptAt().isAfter(now)
                    ? Optional.empty() : Optional.of(cleanup);
        });
        when(repository.lockById(cleanup.getId())).thenAnswer(inv -> Optional.of(cleanup));
        when(repository.findById(cleanup.getId())).thenReturn(Optional.of(cleanup));
    }

    private void makeDue() {
        cleanup.setNextAttemptAt(Instant.now().minusSeconds(1));
    }

    @Test
    void aFailedDeleteStaysOpenWithBackoffThenARetryCompletesItAndARepeatIsANoOp() {
        doThrow(new RuntimeException("store unavailable")).when(storage).deleteFile(KEY);
        Instant before = Instant.now();

        assertThat(service.attempt(cleanup.getId())).isFalse();

        assertThat(cleanup.getStatus()).isEqualTo(Status.FAILED);
        assertThat(cleanup.getAttempts()).isEqualTo(1);
        assertThat(cleanup.getLastError()).isEqualTo("RuntimeException: store unavailable");
        assertThat(cleanup.getNextAttemptAt()).isAfterOrEqualTo(before.plus(Duration.ofMinutes(1)));
        assertThat(cleanup.getClaimToken()).as("claim released").isNull();
        assertThat(cleanup.getCompletedAt()).isNull();
        verify(audit).logAction(eq("GovernmentFileStorageCleanup"), eq(cleanup.getId().toString()),
                eq("STORAGE_CLEANUP_FAILED"), isNull(), anyMap());

        // not due yet: a second worker holding this id cannot skip the backoff
        assertThat(service.attempt(cleanup.getId())).isFalse();
        assertThat(cleanup.getAttempts()).isEqualTo(1);
        verify(storage, times(1)).deleteFile(KEY);

        doNothing().when(storage).deleteFile(anyString());
        makeDue();
        assertThat(service.attempt(cleanup.getId())).isTrue();

        assertThat(cleanup.getStatus()).isEqualTo(Status.COMPLETED);
        assertThat(cleanup.getOutcome()).isEqualTo(Outcome.DELETED);
        assertThat(cleanup.getAttempts()).isEqualTo(2);
        assertThat(cleanup.getLastError()).isNull();
        assertThat(cleanup.getCompletedAt()).isNotNull();
        assertThat(cleanup.getDeletedAt()).isNotNull();
        verify(audit).logAction(eq("GovernmentFileStorageCleanup"), eq(cleanup.getId().toString()),
                eq("STORAGE_CLEANUP_COMPLETED"), isNull(), anyMap());

        // idempotent: a completed cleanup is not attempted again
        assertThat(service.attempt(cleanup.getId())).isTrue();
        assertThat(cleanup.getAttempts()).isEqualTo(2);
        verify(storage, times(2)).deleteFile(KEY);
    }

    /** The claim is committed before the store is called: the lease moves the due time, so no other worker claims. */
    @Test
    void theClaimLeaseExcludesOtherWorkersWhileTheStoreIsCalled() {
        Instant before = Instant.now();
        doAnswer(inv -> {
            assertThat(cleanup.getClaimToken()).as("claimed during the store call").isNotNull();
            assertThat(cleanup.getNextAttemptAt()).isAfterOrEqualTo(before.plus(properties.getClaimLease()));
            assertThat(service.attempt(cleanup.getId())).as("a competing worker").isFalse();
            return null;
        }).when(storage).deleteFile(KEY);

        assertThat(service.attempt(cleanup.getId())).isTrue();

        verify(storage, times(1)).deleteFile(KEY);
        assertThat(cleanup.getAttempts()).isEqualTo(1);
    }

    /** A worker that outlived its claim lease: another claimed the cleanup meanwhile, so its result is discarded. */
    @Test
    void aResultAfterTheClaimLapsedIsDiscarded(CapturedOutput output) {
        UUID otherWorker = UUID.randomUUID();
        doAnswer(inv -> {
            cleanup.setClaimToken(otherWorker);
            return null;
        }).when(storage).deleteFile(KEY);

        assertThat(service.attempt(cleanup.getId())).isFalse();

        assertThat(cleanup.getStatus()).isEqualTo(Status.PENDING);
        assertThat(cleanup.getClaimToken()).isEqualTo(otherWorker);
        verify(audit, never()).logAction(anyString(), anyString(), anyString(), any(), anyMap());
        assertThat(output).contains(GovernmentFileStorageCleanupService.MARKER_CLAIM_LAPSED)
                .contains(cleanup.getId().toString());
    }

    /** An object a government file uses is never deleted, whatever the reason of the cleanup. */
    @Test
    void anObjectAGovernmentFileStillReferencesIsKept(CapturedOutput output) {
        cleanup.setReason(Reason.UPLOAD_INTENT);
        when(files.existsByStorageKey(KEY)).thenReturn(true);

        assertThat(service.attempt(cleanup.getId())).isTrue();

        assertThat(cleanup.getStatus()).isEqualTo(Status.COMPLETED);
        assertThat(cleanup.getOutcome()).isEqualTo(Outcome.STILL_REFERENCED);
        verify(storage, never()).deleteFile(any());
        verify(storage, never()).fileExists(any());
        verify(audit).logAction(eq("GovernmentFileStorageCleanup"), eq(cleanup.getId().toString()),
                eq("STORAGE_CLEANUP_SKIPPED"), isNull(), anyMap());
        assertThat(output).contains(GovernmentFileStorageCleanupService.MARKER_KEPT).doesNotContain(KEY);
    }

    /**
     * M1/L6: an object an upload may have written is deleted, then verified gone after the delay. A late write found
     * at verification is deleted again and verified again; only an absent object completes the cleanup.
     */
    @Test
    void anUploadObjectIsVerifiedAfterItsDeleteAndALateWriteIsDeletedAgain(CapturedOutput output) {
        cleanup.setReason(Reason.UPLOAD_INTENT);
        Instant before = Instant.now();

        assertThat(service.attempt(cleanup.getId())).as("deleted, not yet verified").isFalse();
        assertThat(cleanup.getStatus()).isEqualTo(Status.PENDING);
        assertThat(cleanup.getDeletedAt()).isNotNull();
        assertThat(cleanup.getNextAttemptAt()).isAfterOrEqualTo(before.plus(properties.getVerifyDelay()));
        verify(storage, times(1)).deleteFile(KEY);
        verify(storage, never()).fileExists(any());

        // a late write landed after the delete
        when(storage.fileExists(KEY)).thenReturn(true);
        makeDue();
        assertThat(service.attempt(cleanup.getId())).isFalse();
        assertThat(cleanup.getLateObjects()).isEqualTo(1);
        assertThat(cleanup.getStatus()).isEqualTo(Status.PENDING);
        verify(storage, times(2)).deleteFile(KEY);
        verify(audit).logAction(eq("GovernmentFileStorageCleanup"), eq(cleanup.getId().toString()),
                eq("STORAGE_CLEANUP_LATE_OBJECT"), isNull(), anyMap());
        assertThat(output).contains(GovernmentFileStorageCleanupService.MARKER_LATE_OBJECT).doesNotContain(KEY);

        when(storage.fileExists(KEY)).thenReturn(false);
        makeDue();
        assertThat(service.attempt(cleanup.getId())).isTrue();
        assertThat(cleanup.getStatus()).isEqualTo(Status.COMPLETED);
        assertThat(cleanup.getOutcome()).isEqualTo(Outcome.DELETED);
        assertThat(cleanup.getAttempts()).isEqualTo(3);
        verify(storage, times(2)).deleteFile(KEY);
    }

    /** A failed verification keeps the delete time: the next attempt verifies again instead of deleting blindly. */
    @Test
    void aFailedVerificationIsRetriedAsAVerification() {
        cleanup.setReason(Reason.UPLOAD_INTENT);
        cleanup.setDeletedAt(Instant.now().minusSeconds(900));
        when(storage.fileExists(KEY)).thenThrow(new RuntimeException("head failed"));

        assertThat(service.attempt(cleanup.getId())).isFalse();
        assertThat(cleanup.getStatus()).isEqualTo(Status.FAILED);
        assertThat(cleanup.getDeletedAt()).isNotNull();

        doReturn(false).when(storage).fileExists(KEY);
        makeDue();
        assertThat(service.attempt(cleanup.getId())).isTrue();
        verify(storage, never()).deleteFile(any());
    }

    @Test
    void aFailureLogsItsMarkerWithIdsButNoKeyOrMessage(CapturedOutput output) {
        doThrow(new RuntimeException("cannot delete " + KEY)).when(storage).deleteFile(KEY);

        service.attempt(cleanup.getId());

        assertThat(output).contains(GovernmentFileStorageCleanupService.MARKER_FAILED)
                .contains("cleanupId=" + cleanup.getId()).contains("errorType=RuntimeException")
                .doesNotContain("secret-name").doesNotContain("cannot delete");
        assertThat(cleanup.getLastError()).as("the detail stays in the access-controlled row").contains(KEY);
    }

    /** M2: an attempt opens its own short transactions and never nests one inside a caller's. */
    @Test
    void anAttemptRefusesToRunInsideATransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.attempt(cleanup.getId())).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("without a transaction");
            assertThatThrownBy(() -> service.recordUploadIntent(KEY, UUID.randomUUID()))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(service.attemptQuietly(cleanup.getId())).isFalse();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verify(storage, never()).deleteFile(any());
    }

    /**
     * M1: the intent is due at the end of the upload lease; its write must start before the lease minus one call and
     * the one-minute margin (F8), which is still after the intent was recorded.
     */
    @Test
    void anUploadIntentIsDueWhenItsLeaseEnds() {
        when(repository.save(any())).thenAnswer(inv -> {
            GovernmentFileStorageCleanup saved = inv.getArgument(0);
            saved.setId(UUID.randomUUID());
            cleanup = saved;
            return saved;
        });
        Instant before = Instant.now();

        GovernmentFileStorageCleanupService.UploadIntent intent = service.recordUploadIntent(KEY, UUID.randomUUID());

        assertThat(cleanup.getReason()).isEqualTo(Reason.UPLOAD_INTENT);
        assertThat(cleanup.getStatus()).isEqualTo(Status.PENDING);
        assertThat(cleanup.getNextAttemptAt()).isAfterOrEqualTo(before.plus(properties.getUploadLease()));
        assertThat(intent.writeDeadline())
                .isEqualTo(cleanup.getNextAttemptAt().minus(Duration.ofSeconds(120)).minus(Duration.ofMinutes(1)));
        assertThat(intent.writeDeadline()).isAfter(before);
    }

    /** The commit fence: an untouched intent is removed with the row's commit; a claimed one refuses the upload. */
    @Test
    void theUploadCommitFenceRemovesAnUntouchedIntentAndRefusesAClaimedOne(CapturedOutput output) {
        cleanup.setReason(Reason.UPLOAD_INTENT);
        service.completeUploadIntent(cleanup.getId());
        verify(repository).delete(cleanup);

        cleanup.setAttempts(1);
        assertThatThrownBy(() -> service.completeUploadIntent(cleanup.getId())).isInstanceOf(ConflictException.class);
        cleanup.setAttempts(0);
        cleanup.setClaimToken(UUID.randomUUID());
        assertThatThrownBy(() -> service.completeUploadIntent(cleanup.getId())).isInstanceOf(ConflictException.class);
        when(repository.lockById(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.completeUploadIntent(UUID.randomUUID()))
                .isInstanceOf(ConflictException.class);
        verify(repository, times(1)).delete(any(GovernmentFileStorageCleanup.class));
        assertThat(output).contains(GovernmentFileStorageCleanupService.MARKER_UPLOAD_FENCED);
    }

    @Test
    void anAbandonedUploadIsMadeDueOnlyIfTheDatabaseMovedIt() {
        when(repository.makeDue(eq(cleanup.getId()), any())).thenReturn(1);
        assertThat(service.makeUploadDue(cleanup.getId())).isTrue();
        when(repository.makeDue(eq(cleanup.getId()), any())).thenReturn(0);
        assertThat(service.makeUploadDue(cleanup.getId())).isFalse();
    }

    /** L5: bounded batches, each in its own transaction, stopping at the first short batch or the batch limit. */
    @Test
    void retentionDeletesInBoundedBatches() {
        Instant cutoff = Instant.now();
        when(repository.deleteCompletedBefore(cutoff, 10)).thenReturn(10, 10, 3);
        assertThat(service.purgeCompletedBefore(cutoff, 10, 20)).isEqualTo(23);
        verify(repository, times(3)).deleteCompletedBefore(cutoff, 10);

        when(repository.deleteCompletedBefore(cutoff, 5)).thenReturn(5);
        assertThat(service.purgeCompletedBefore(cutoff, 5, 4)).as("capped by max batches").isEqualTo(20);
        verify(repository, times(4)).deleteCompletedBefore(cutoff, 5);
    }

    @Test
    void signalsAreReadFromOneRowOfMixedNumberTypes() {
        when(repository.signals()).thenReturn(List.<Object[]>of(new Object[] { 4L, 1L, new BigDecimal("3600"),
                new BigDecimal("1793000000") }));
        assertThat(service.signals()).isEqualTo(new GovernmentFileStorageCleanupService.Signals(4, 1, 3600,
                1793000000L));
    }

    /** Leases shorter than the store's longest call (plus a minute) are refused at startup. */
    @Test
    void leasesMustOutliveTheStoresLongestCall() {
        Duration call = Duration.ofSeconds(120);
        assertThatCode(() -> GovernmentFileStorageCleanupService.checkLeases(properties, call))
                .doesNotThrowAnyException();

        GovernmentFileStorageCleanupProperties shortUpload = new GovernmentFileStorageCleanupProperties();
        shortUpload.setUploadLease(Duration.ofSeconds(150));
        assertThatThrownBy(() -> GovernmentFileStorageCleanupService.checkLeases(shortUpload, call))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("upload-lease");

        GovernmentFileStorageCleanupProperties shortClaim = new GovernmentFileStorageCleanupProperties();
        shortClaim.setClaimLease(Duration.ofMinutes(4));
        assertThatThrownBy(() -> GovernmentFileStorageCleanupService.checkLeases(shortClaim, call))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("claim-lease");

        GovernmentFileStorageCleanupProperties shortVerify = new GovernmentFileStorageCleanupProperties();
        shortVerify.setVerifyDelay(Duration.ofSeconds(90));
        assertThatThrownBy(() -> GovernmentFileStorageCleanupService.checkLeases(shortVerify, call))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("verify-delay");
    }

    @Test
    void backoffDoublesFromTheFirstRetryUpToTheMaximum() {
        Duration first = Duration.ofMinutes(1);
        Duration max = Duration.ofHours(6);
        assertThat(GovernmentFileStorageCleanupService.backoff(1, first, max)).isEqualTo(Duration.ofMinutes(1));
        assertThat(GovernmentFileStorageCleanupService.backoff(2, first, max)).isEqualTo(Duration.ofMinutes(2));
        assertThat(GovernmentFileStorageCleanupService.backoff(5, first, max)).isEqualTo(Duration.ofMinutes(16));
        assertThat(GovernmentFileStorageCleanupService.backoff(10, first, max)).isEqualTo(Duration.ofHours(6));
        assertThat(GovernmentFileStorageCleanupService.backoff(1000, first, max)).isEqualTo(Duration.ofHours(6));
        assertThat(service.backoff(3)).isEqualTo(Duration.ofMinutes(4));
    }
}
