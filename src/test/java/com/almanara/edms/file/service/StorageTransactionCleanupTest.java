package com.almanara.edms.file.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.almanara.edms.common.web.CapturedLogs;

/** F1: a storage object follows the outcome of the database transaction, and no key reaches the logs. */
class StorageTransactionCleanupTest {

    private static final String KEY = "signatures/secret-KEY-123.png";

    private final FileStorageService store = mock(FileStorageService.class);

    @BeforeEach
    void startSynchronization() {
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void clear() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void rollbackDeletesTheKeyOnce() {
        StorageTransactionCleanup.deleteOnRollback(store, KEY, "signature image");

        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(store, times(1)).deleteFile(KEY);
    }

    @Test
    void commitNeverDeletesTheKey() {
        register();

        TransactionSynchronizationUtils.triggerAfterCommit();
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED);

        verify(store, never()).deleteFile(KEY);
    }

    @Test
    void anUnknownOutcomeNeverDeletesTheKey() {
        register();

        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_UNKNOWN);

        verify(store, never()).deleteFile(KEY);
    }

    @Test
    void aFailingDeleteIsSwallowedAndLoggedWithoutTheKey() {
        doThrow(new RuntimeException("R2 failed for " + KEY)).when(store).deleteFile(KEY);
        register();

        try (CapturedLogs logs = new CapturedLogs(StorageTransactionCleanup.class)) {
            TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

            assertThat(logs.eventCount()).isEqualTo(1);
            assertThat(logs.text()).contains("signature image").contains("RuntimeException")
                    .doesNotContain("secret-KEY-123");
        }
        verify(store).deleteFile(KEY);
    }

    @Test
    void aNullKeyRegistersNothing() {
        StorageTransactionCleanup.deleteOnRollback(store, null, "signature image");

        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
    }

    @Test
    void withoutASynchronizationDeleteOnRollbackDoesNothingAndAfterCommitRunsAtOnce() {
        TransactionSynchronizationManager.clearSynchronization();
        AtomicInteger runs = new AtomicInteger();

        StorageTransactionCleanup.deleteOnRollback(store, KEY, "signature image");
        StorageTransactionCleanup.afterCommit(runs::incrementAndGet);

        verify(store, never()).deleteFile(KEY);
        assertThat(runs).hasValue(1);
    }

    @Test
    void afterCommitWaitsForTheCommit() {
        AtomicInteger runs = new AtomicInteger();

        StorageTransactionCleanup.afterCommit(runs::incrementAndGet);
        assertThat(runs).hasValue(0);

        TransactionSynchronizationUtils.triggerAfterCommit();

        assertThat(runs).hasValue(1);
    }

    @Test
    void afterCommitNeverRunsOnRollback() {
        AtomicInteger runs = new AtomicInteger();
        StorageTransactionCleanup.afterCommit(runs::incrementAndGet);

        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(runs).hasValue(0);
    }

    @Test
    void anExceptionFromTheActionIsLoggedByClassOnly() {
        try (CapturedLogs logs = new CapturedLogs(StorageTransactionCleanup.class)) {
            StorageTransactionCleanup.afterCommit(() -> {
                throw new IllegalStateException("cannot delete " + KEY);
            });

            TransactionSynchronizationUtils.triggerAfterCommit();

            assertThat(logs.text()).contains("IllegalStateException").doesNotContain("secret-KEY-123");
        }
    }

    @Test
    void anExceptionFromTheActionWithoutASynchronizationIsSwallowed() {
        TransactionSynchronizationManager.clearSynchronization();

        try (CapturedLogs logs = new CapturedLogs(StorageTransactionCleanup.class)) {
            StorageTransactionCleanup.afterCommit(() -> {
                throw new IllegalStateException("cannot delete " + KEY);
            });

            assertThat(logs.text()).contains("IllegalStateException").doesNotContain("secret-KEY-123");
        }
    }

    private void register() {
        StorageTransactionCleanup.deleteOnRollback(store, KEY, "signature image");
    }
}
