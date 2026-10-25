package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.support.TransactionSynchronization;

import com.almanara.edms.document.engine.ledger.BulkGenerationLedger;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.GateResult;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Body;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;
import com.almanara.edms.document.engine.service.BulkItemProtocol.ItemResult;
import com.almanara.edms.document.engine.service.BulkItemProtocol.Status;
import com.almanara.edms.document.engine.service.ItemDecision.Outcome;
import com.almanara.edms.document.generated.entity.GeneratedDocument;

/**
 * Spec 011 T030.6: call order and case selection of {@link BulkItemProtocol} with a stubbed runner and ledger. The
 * runner stub executes the body and the rollback predicate like the real one and reports a chosen classification; the
 * real classification and the real SQL are proven by {@code BulkItemProtocolPostgresTest}.
 */
class BulkItemProtocolTest {

    private static final Duration WAIT = Duration.ofMillis(500);

    private final BulkTransactionRunner runner = mock(BulkTransactionRunner.class);
    private final BulkGenerationLedger ledger = mock(BulkGenerationLedger.class);
    private final BulkItemProtocol protocol = new BulkItemProtocol(runner, ledger);
    private final UUID requestId = UUID.randomUUID();
    private final UUID itemId = UUID.randomUUID();
    private final AtomicBoolean rollbackAsked = new AtomicBoolean();
    private final AtomicBoolean bodyRan = new AtomicBoolean();

    @BeforeEach
    void openGateAndPendingItem() {
        when(ledger.takeGate(requestId, WAIT)).thenReturn(GateResult.OPEN);
        when(ledger.findItemState(itemId)).thenReturn(Optional.of("PENDING"));
        when(ledger.markItemOutcome(eq(itemId), anyString(), any(), any(), any())).thenReturn(true);
    }

    @SuppressWarnings("unchecked")
    private void runnerReports(Classification classification, int completionStatus) {
        when(runner.run(any(Body.class), any(Predicate.class))).thenAnswer(invocation -> {
            Body<Object> body = invocation.getArgument(0);
            Predicate<Object> predicate = invocation.getArgument(1);
            Object result = null;
            Throwable failure = null;
            try {
                result = body.execute();
                rollbackAsked.set(predicate.test(result));
            } catch (Throwable t) {
                failure = t;
            }
            return new RunOutcome<>(classification, result, failure, false, false, false, null, completionStatus);
        });
    }

    private void committedByTheRunner() {
        runnerReports(Classification.COMMITTED, TransactionSynchronization.STATUS_COMMITTED);
    }

    private ItemResult run(Body<ItemDecision> body) {
        return protocol.run(requestId, itemId, WAIT, () -> {
            bodyRan.set(true);
            return body.execute();
        });
    }

    private static GeneratedDocument document() {
        GeneratedDocument document = mock(GeneratedDocument.class);
        when(document.getId()).thenReturn(UUID.randomUUID());
        when(document.getDocumentNumber()).thenReturn("DOC-1");
        return document;
    }

    // ---- call order

    @Test
    void takesTheGateThenRechecksTheItemThenRunsTheBodyThenWritesTheOutcomeAndTheEventAndAsksForNoRollback() {
        committedByTheRunner();
        GeneratedDocument document = document();

        ItemResult result = run(() -> new ItemDecision(Outcome.QUEUED, null, document, false, true));

        InOrder order = inOrder(ledger);
        order.verify(ledger).takeGate(requestId, WAIT);
        order.verify(ledger).findItemState(itemId);
        order.verify(ledger).markItemOutcome(itemId, "QUEUED", null, document.getId(), "DOC-1");
        order.verify(ledger).insertItemOutcomeEvent(requestId, itemId, "QUEUED");
        assertThat(bodyRan).isTrue();
        assertThat(rollbackAsked).isFalse();
        assertThat(result.status()).isEqualTo(Status.RECORDED);
        assertThat(result.itemState()).isEqualTo("QUEUED");
        assertThat(result.ledgerOnly()).isFalse();
    }

    // ---- Case 1

    @Test
    void aTypedOutcomeFoundBeforeAnyEffectIsWrittenLedgerOnlyAndRecordedWhenTheRunnerCommits() {
        committedByTheRunner();

        ItemResult result = run(() -> ItemDecision.rejected("NO_TEMPLATE", false));

        verify(ledger).markItemOutcome(itemId, "REJECTED", "NO_TEMPLATE", null, null);
        verify(ledger).insertItemOutcomeEvent(requestId, itemId, "REJECTED");
        assertThat(rollbackAsked).isFalse();
        assertThat(result.status()).isEqualTo(Status.RECORDED);
        assertThat(result.reasonCode()).isEqualTo("NO_TEMPLATE");
        assertThat(result.ledgerOnly()).isTrue();
    }

    @Test
    void theProtocolRecordsNothingItselfWhenTheRunnerDoesNotCommit() {
        // the runner found the transaction rollback-only: it rolled back and confirmed it; no recorder exists yet
        runnerReports(Classification.CONFIRMED_ROLLBACK, TransactionSynchronization.STATUS_ROLLED_BACK);

        ItemResult result = run(() -> ItemDecision.rejected("NUMBERING_INACTIVE", false));

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(result.rollbackConfirmed()).isTrue();
        assertThat(result.itemState()).isNull();
        assertThat(result.reasonCode()).isNull();
        assertThat(result.decision().reason()).isEqualTo("NUMBERING_INACTIVE");
    }

    // ---- Case 3

    @Test
    void anUncertainTransactionIsUnknownWithNoOutcomeAndNoConfirmedRollback() {
        runnerReports(Classification.UNCERTAIN, TransactionSynchronization.STATUS_UNKNOWN);

        ItemResult result = run(() -> new ItemDecision(Outcome.QUEUED, null, document(), false, true));

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(result.rollbackConfirmed()).isFalse();
        assertThat(result.itemState()).isNull();
        assertThat(result.classification()).isEqualTo(Classification.UNCERTAIN);
    }

    @Test
    void aTransactionThatNeverStartedIsUnknownAndTheBodyNeverRan() {
        when(runner.run(any(Body.class), any(Predicate.class))).thenReturn(new RunOutcome<>(Classification.UNCERTAIN,
                null, null, false, false, false, new IllegalStateException("x"), BulkTransactionRunner.NO_COMPLETION));

        ItemResult result = run(() -> ItemDecision.rejected("NO_TEMPLATE", false));

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(result.decision()).isNull();
        assertThat(bodyRan).isFalse();
    }

    @Test
    void aBodyFailureIsNeverRecordedAndKeepsTheFailureForALaterRecorder() {
        runnerReports(Classification.CONFIRMED_ROLLBACK, TransactionSynchronization.STATUS_ROLLED_BACK);
        IllegalStateException failure = new IllegalStateException("boom");

        ItemResult result = run(() -> {
            throw failure;
        });

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(result.bodyFailure()).isSameAs(failure);
        assertThat(result.rollbackConfirmed()).isTrue();
        verify(ledger, never()).markItemOutcome(any(), any(), any(), any(), any());
        verify(ledger, never()).insertItemOutcomeEvent(any(), any(), any());
    }

    // ---- gate and item recheck

    @Test
    void aClosedRequestWritesNothingRunsNoBodyAndIsRolledBack() {
        when(ledger.takeGate(requestId, WAIT)).thenReturn(GateResult.NOT_OPEN);
        runnerReports(Classification.CONFIRMED_ROLLBACK, TransactionSynchronization.STATUS_ROLLED_BACK);

        ItemResult result = run(() -> ItemDecision.rejected("NO_TEMPLATE", false));

        assertThat(result.status()).isEqualTo(Status.GATE_CLOSED);
        assertThat(bodyRan).isFalse();
        assertThat(rollbackAsked).isTrue();
        verify(ledger, never()).findItemState(any());
        verify(ledger, never()).markItemOutcome(any(), any(), any(), any(), any());
    }

    @Test
    void anUnknownRequestIsTreatedAsAClosedGate() {
        when(ledger.takeGate(requestId, WAIT)).thenReturn(GateResult.NOT_FOUND);
        runnerReports(Classification.CONFIRMED_ROLLBACK, TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(run(() -> ItemDecision.rejected("X", false)).status()).isEqualTo(Status.GATE_CLOSED);
        assertThat(bodyRan).isFalse();
    }

    @Test
    void aGateThatCannotBeTakenIsReportedAsUnavailableWithNothingWritten() {
        when(ledger.takeGate(requestId, WAIT)).thenThrow(new CannotAcquireLockException("lock timeout"));
        runnerReports(Classification.CONFIRMED_ROLLBACK, TransactionSynchronization.STATUS_ROLLED_BACK);

        ItemResult result = run(() -> ItemDecision.rejected("X", false));

        assertThat(result.status()).isEqualTo(Status.GATE_UNAVAILABLE);
        assertThat(bodyRan).isFalse();
        verify(ledger, never()).markItemOutcome(any(), any(), any(), any(), any());
    }

    @Test
    void anItemThatIsNoLongerPendingWritesNothingRunsNoBodyAndIsRolledBack() {
        when(ledger.findItemState(itemId)).thenReturn(Optional.of("UNRESOLVED"));
        runnerReports(Classification.CONFIRMED_ROLLBACK, TransactionSynchronization.STATUS_ROLLED_BACK);

        ItemResult result = run(() -> ItemDecision.rejected("X", false));

        assertThat(result.status()).isEqualTo(Status.ITEM_NOT_PENDING);
        assertThat(bodyRan).isFalse();
        assertThat(rollbackAsked).isTrue();
    }

    @Test
    void aMissingItemIsNotPending() {
        when(ledger.findItemState(itemId)).thenReturn(Optional.empty());
        runnerReports(Classification.CONFIRMED_ROLLBACK, TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(run(() -> ItemDecision.rejected("X", false)).status()).isEqualTo(Status.ITEM_NOT_PENDING);
        assertThat(bodyRan).isFalse();
    }

    // ---- conditional update and decisions that must not commit

    @Test
    void aZeroRowOutcomeUpdateAfterEffectsRollsBackAndAppendsNoEvent() {
        when(ledger.markItemOutcome(eq(itemId), anyString(), any(), any(), any())).thenReturn(false);
        runnerReports(Classification.CONFIRMED_ROLLBACK, TransactionSynchronization.STATUS_ROLLED_BACK);

        ItemResult result = run(() -> new ItemDecision(Outcome.QUEUED, null, document(), false, true));

        assertThat(result.status()).isEqualTo(Status.ITEM_NOT_PENDING);
        assertThat(rollbackAsked).isTrue();
        verify(ledger, never()).insertItemOutcomeEvent(any(), any(), any());
    }

    @Test
    void aZeroRowUpdateAfterEffectsWithAnUnconfirmedRollbackIsUnknownNotAClaim() {
        when(ledger.markItemOutcome(eq(itemId), anyString(), any(), any(), any())).thenReturn(false);
        runnerReports(Classification.UNCERTAIN, TransactionSynchronization.STATUS_UNKNOWN);

        ItemResult result = run(() -> new ItemDecision(Outcome.QUEUED, null, document(), false, true));

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
    }

    @Test
    void aDecisionThatWroteEffectsAndIsNotQueuedMustRollBackAndWritesNoLedgerRow() {
        runnerReports(Classification.CONFIRMED_ROLLBACK, TransactionSynchronization.STATUS_ROLLED_BACK);

        ItemResult result = run(() -> new ItemDecision(Outcome.ALREADY_EXISTS, null, document(), false, true));

        assertThat(result.status()).isEqualTo(Status.UNKNOWN);
        assertThat(rollbackAsked).isTrue();
        verify(ledger, never()).markItemOutcome(any(), any(), any(), any(), any());
    }

    @Test
    void aFailedDocumentFoundUnderTheLockAndALostRaceAreNotRecordableItemOutcomes() {
        runnerReports(Classification.CONFIRMED_ROLLBACK, TransactionSynchronization.STATUS_ROLLED_BACK);

        for (Outcome outcome : new Outcome[] {Outcome.EXISTING_FAILED, Outcome.LOST_RACE}) {
            ItemResult result = run(() -> new ItemDecision(outcome, null, null, false, false));
            assertThat(result.status()).isEqualTo(Status.UNKNOWN);
            assertThat(rollbackAsked).isTrue();
        }
        verify(ledger, never()).markItemOutcome(any(), any(), any(), any(), any());
    }

    @Test
    void aRetryPathInProgressDocumentIsRecordedLedgerOnly() {
        committedByTheRunner();
        GeneratedDocument document = document();

        ItemResult result = run(() -> new ItemDecision(Outcome.IN_PROGRESS, null, document, false, false));

        verify(ledger).markItemOutcome(itemId, "IN_PROGRESS", null, document.getId(), "DOC-1");
        assertThat(result.status()).isEqualTo(Status.RECORDED);
        assertThat(result.ledgerOnly()).isTrue();
    }
}
