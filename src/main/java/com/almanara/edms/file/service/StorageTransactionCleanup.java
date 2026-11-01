package com.almanara.edms.file.service;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import lombok.extern.slf4j.Slf4j;

/**
 * Ties storage side effects to the outcome of the surrounding database transaction. Nothing here logs a storage key
 * or an exception message: only a description of what was handled and the exception class.
 */
@Slf4j
public final class StorageTransactionCleanup {

    private StorageTransactionCleanup() {
    }

    /**
     * Deletes {@code key} if the transaction rolls back (and only then: an unknown outcome may have committed, so
     * the object is kept). Best-effort. Does nothing without an active transaction synchronization.
     */
    public static void deleteOnRollback(FileStorageService store, String key, String what) {
        if (key == null || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    store.deleteFile(key);
                } catch (Exception e) {
                    log.warn("Could not delete the uploaded {} after a rollback ({})", what,
                            e.getClass().getSimpleName());
                }
            }
        });
    }

    /**
     * Runs {@code action} after the transaction commits, or at once when no transaction synchronization is active.
     * An exception from the action is logged by class only and never propagates.
     */
    public static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            runQuietly(action);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                runQuietly(action);
            }
        });
    }

    private static void runQuietly(Runnable action) {
        try {
            action.run();
        } catch (Exception e) {
            log.warn("An after-commit storage action failed ({})", e.getClass().getSimpleName());
        }
    }
}
