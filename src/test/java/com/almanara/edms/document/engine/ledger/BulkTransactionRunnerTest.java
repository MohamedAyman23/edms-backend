package com.almanara.edms.document.engine.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;

/** Spec 011 T030.2: the runner's guard clauses that need no database. Real commit/rollback behavior: the PostgreSQL test. */
class BulkTransactionRunnerTest {

    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final BulkTransactionRunner runner = new BulkTransactionRunner(manager);

    @Test
    void aTransactionThatCannotBeStartedIsUncertainAndTheBodyNeverRuns() {
        when(manager.getTransaction(any())).thenThrow(new CannotCreateTransactionException("no connection"));
        AtomicBoolean ran = new AtomicBoolean();

        RunOutcome<String> outcome = runner.run(() -> {
            ran.set(true);
            return "x";
        });

        assertThat(outcome.classification()).isEqualTo(Classification.UNCERTAIN);
        assertThat(outcome.transactionFailure()).isInstanceOf(CannotCreateTransactionException.class);
        assertThat(ran).isFalse();
        verify(manager, never()).commit(any());
        verify(manager, never()).rollback(any());
    }

    @Test
    void withoutAnActiveSynchronizationNothingCanBeConfirmedSoTheBodyNeverRunsAndTheTransactionIsRolledBack() {
        TransactionStatus status = mock(TransactionStatus.class);
        when(manager.getTransaction(any())).thenReturn(status);
        AtomicBoolean ran = new AtomicBoolean();

        RunOutcome<String> outcome = runner.run(() -> {
            ran.set(true);
            return "x";
        });

        assertThat(outcome.classification()).isEqualTo(Classification.UNCERTAIN);
        assertThat(ran).isFalse();
        verify(manager).rollback(status);
        verify(manager, never()).commit(any());
    }

    @Test
    void itRefusesToRunInsideAnotherTransactionContext() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThatThrownBy(() -> runner.run(() -> "x")).isInstanceOf(IllegalStateException.class);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        verify(manager, never()).getTransaction(any());
    }
}
