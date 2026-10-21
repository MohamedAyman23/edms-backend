package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronization;

import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;

/**
 * Spec 011 S-01 (DEC-13): the runner's classification on a transaction manager without a database. It closes two
 * gaps found in review: the rollback-request predicate (a duplicate found after a number was taken) and an
 * {@link Error} thrown by the body. Real commit and rollback behavior is covered by the PostgreSQL test.
 */
class BulkTransactionRunnerClassificationTest {

    private final RecordingTransactionManager tx = new RecordingTransactionManager();
    private final BulkTransactionRunner runner = new BulkTransactionRunner(tx);

    @Test
    void aSuccessfulBodyIsCommittedAndObservedAsCommitted() {
        RunOutcome<String> outcome = runner.run(() -> "ok");

        assertThat(outcome.classification()).isEqualTo(Classification.COMMITTED);
        assertThat(outcome.result()).isEqualTo("ok");
        assertThat(tx.committed).isEqualTo(1);
        assertThat(tx.rolledBack).isZero();
    }

    @Test
    void aRollbackRequestedFromTheResultRollsBackAndIsConfirmedWithTheResultKept() {
        RunOutcome<String> outcome = runner.run(() -> "duplicate", "duplicate"::equals);

        assertThat(outcome.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(outcome.result()).isEqualTo("duplicate");
        assertThat(outcome.bodyFailure()).isNull();
        assertThat(outcome.completionStatus()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
        assertThat(tx.committed).isZero();
        assertThat(tx.rolledBack).isEqualTo(1);
    }

    @Test
    void aPredicateThatDeclinesLeavesTheCommitToHappen() {
        RunOutcome<String> outcome = runner.run(() -> "queued", "duplicate"::equals);

        assertThat(outcome.classification()).isEqualTo(Classification.COMMITTED);
        assertThat(tx.committed).isEqualTo(1);
    }

    @Test
    void aBodyFailureIsAConfirmedRollbackThatKeepsTheFailure() {
        IllegalStateException failure = new IllegalStateException("boom");

        RunOutcome<String> outcome = runner.run(() -> {
            throw failure;
        });

        assertThat(outcome.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(outcome.bodyFailure()).isSameAs(failure);
        assertThat(outcome.result()).isNull();
        assertThat(tx.rolledBack).isEqualTo(1);
    }

    @Test
    void anErrorFromTheBodyRollsBackAndIsRethrownNotSwallowed() {
        AssertionError error = new AssertionError("fatal");

        assertThatThrownBy(() -> runner.run(() -> {
            throw error;
        })).isSameAs(error);

        assertThat(tx.rolledBack).isEqualTo(1);
        assertThat(tx.committed).isZero();
    }

    @Test
    void aRollbackOnlyTransactionIsRolledBackEvenThoughTheBodyReturned() {
        RunOutcome<String> outcome = runner.run(() -> {
            tx.markCurrentRollbackOnly();
            return "looks fine";
        });

        assertThat(outcome.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(outcome.rollbackOnlyObserved()).isTrue();
        assertThat(tx.committed).isZero();
        assertThat(tx.rolledBack).isEqualTo(1);
    }

    @Test
    void anyCommitExceptionIsUncertainEvenWhenTheManagerSaysItRolledBack() {
        tx.commitFailure = new IllegalStateException("flush failed at commit");

        RunOutcome<String> outcome = runner.run(() -> "ok");

        assertThat(outcome.classification()).isEqualTo(Classification.UNCERTAIN);
        assertThat(outcome.transactionFailure()).isSameAs(tx.commitFailure);
    }

    @Test
    void aCommitWhoseResultIsUnknownIsUncertain() {
        tx.commitFailure = new TransactionSystemException("connection lost during commit");

        RunOutcome<String> outcome = runner.run(() -> "ok");

        assertThat(outcome.classification()).isEqualTo(Classification.UNCERTAIN);
        assertThat(outcome.completionStatus()).isEqualTo(TransactionSynchronization.STATUS_UNKNOWN);
    }

    @Test
    void aFailedRollbackIsUncertainAndNotClaimedAsConfirmed() {
        tx.rollbackFailure = new TransactionSystemException("rollback failed");

        RunOutcome<String> outcome = runner.run(() -> {
            throw new IllegalStateException("boom");
        });

        assertThat(outcome.classification()).isEqualTo(Classification.UNCERTAIN);
        assertThat(outcome.transactionFailure()).isSameAs(tx.rollbackFailure);
    }
}
