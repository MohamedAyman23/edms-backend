package com.almanara.edms.document.engine.service;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.almanara.edms.document.engine.ledger.BulkGenerationLedger;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.GateResult;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The item transaction of a bulk request (spec 011, plan B.0.5, B.0.6 and the B.4 worker sequence, Case 1 and Case 3).
 * Inside one {@link BulkTransactionRunner} transaction it: takes the gate, rechecks that the item is still
 * {@code PENDING}, runs the executor body it is given, then writes the conditional item outcome and the item event.
 * Whether that outcome commits is the runner's decision, not this class's: the runner reads the rollback-only flags
 * (local and global) before {@code commit()} and rolls back instead of committing an unhealthy transaction.
 * <ul>
 * <li>{@link Status#RECORDED}: the runner reported {@code COMMITTED}. This covers the success with effects and Case 1
 * (a typed outcome found before any business effect, ledger-only).</li>
 * <li>{@link Status#GATE_CLOSED}, {@link Status#GATE_UNAVAILABLE}, {@link Status#ITEM_NOT_PENDING}: nothing was
 * written and the transaction was rolled back; the item is left as it was.</li>
 * <li>{@link Status#UNKNOWN}: Case 3, and, until the recorder exists (T030.7), also a confirmed rollback. Nothing is
 * recorded, the item stays {@code PENDING} and the state is for the response only. A rollback is never read as
 * proof from an exception, and the work is never re-executed here.</li>
 * </ul>
 * The class starts no transaction of its own and adds none to the executor; it must be called outside any transaction,
 * as the runner requires. It reads no exception message.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BulkItemProtocol {

    public enum Status {
        /** The item outcome and its event are committed. */
        RECORDED,
        /** The request is closed or unknown: nothing written. */
        GATE_CLOSED,
        /** The gate could not be taken (lock timeout or database error): nothing written. */
        GATE_UNAVAILABLE,
        /** The item is no longer {@code PENDING} (another writer finished it first): nothing written. */
        ITEM_NOT_PENDING,
        /** Response-only: nothing is recorded and the item stays {@code PENDING}. */
        UNKNOWN
    }

    /**
     * @param decision        what the body decided; null when it threw or never ran
     * @param itemState       the recorded ledger state for {@code RECORDED}, else null
     * @param reasonCode      the recorded reason for {@code RECORDED}, else null
     * @param classification  the runner's classification; null when the runner was not reached
     * @param rollbackConfirmed the runner confirmed its own rollback (the precondition of the recorder, T030.7)
     * @param bodyFailure     what the body threw, if anything; for the later recorder, never recorded here
     */
    public record ItemResult(Status status, ItemDecision decision, String itemState, String reasonCode,
            Classification classification, boolean rollbackConfirmed, Throwable bodyFailure) {

        public boolean ledgerOnly() {
            return status == Status.RECORDED && decision != null && !decision.effectsWritten();
        }
    }

    /** What the transaction body found; {@code rollback} makes the runner roll back although the body returned. */
    private record Step(Status status, ItemDecision decision, String itemState, String reasonCode,
            boolean rollback) {

        static Step stop(Status status) {
            return new Step(status, null, null, null, true);
        }

        static Step stop(Status status, ItemDecision decision) {
            return new Step(status, decision, null, null, true);
        }
    }

    private final BulkTransactionRunner runner;
    private final BulkGenerationLedger ledger;

    public ItemResult run(UUID requestId, UUID itemId, Duration gateWait,
            BulkTransactionRunner.Body<ItemDecision> body) {
        boolean[] gateFailed = {false};
        Step[] seen = {null};
        RunOutcome<Step> outcome = runner.run(() -> {
            Step step = transaction(requestId, itemId, gateWait, body, gateFailed);
            seen[0] = step;
            return step;
        }, step -> step.rollback());

        // A stop before any effect is known whatever the rollback reported (the gate is a lock only). A stop after
        // effects were written is known only when the rollback is confirmed; otherwise it is Case 3.
        Step step = seen[0];
        if (step != null && (step.status() == Status.GATE_CLOSED || step.status() == Status.ITEM_NOT_PENDING)
                && (step.decision() == null || !step.decision().effectsWritten()
                        || outcome.classification() == Classification.CONFIRMED_ROLLBACK)) {
            return new ItemResult(step.status(), step.decision(), null, null, outcome.classification(),
                    outcome.classification() == Classification.CONFIRMED_ROLLBACK, null);
        }
        if (gateFailed[0] && outcome.bodyFailure() != null) {
            return new ItemResult(Status.GATE_UNAVAILABLE, null, null, null, outcome.classification(),
                    outcome.classification() == Classification.CONFIRMED_ROLLBACK, outcome.bodyFailure());
        }
        ItemDecision decision = step == null ? null : step.decision();
        if (outcome.classification() == Classification.COMMITTED && step != null) {
            return new ItemResult(Status.RECORDED, decision, step.itemState(), step.reasonCode(),
                    Classification.COMMITTED, false, null);
        }
        // Case 3, or a confirmed rollback with no recorder yet: nothing written, the item stays PENDING
        log.warn("Bulk item {} not recorded ({}, rollbackOnly={})", itemId, outcome.classification(),
                outcome.rollbackOnlyObserved());
        return new ItemResult(Status.UNKNOWN, decision, null, null, outcome.classification(),
                outcome.classification() == Classification.CONFIRMED_ROLLBACK, outcome.bodyFailure());
    }

    private Step transaction(UUID requestId, UUID itemId, Duration gateWait,
            BulkTransactionRunner.Body<ItemDecision> body, boolean[] gateFailed) throws Exception {
        GateResult gate;
        try {
            gate = ledger.takeGate(requestId, gateWait);
        } catch (RuntimeException e) {
            gateFailed[0] = true;
            throw e;
        }
        if (gate != GateResult.OPEN) {
            return Step.stop(Status.GATE_CLOSED);
        }
        Optional<String> state = ledger.findItemState(itemId);
        if (state.isEmpty() || !BulkGenerationLedger.ITEM_PENDING.equals(state.get())) {
            return Step.stop(Status.ITEM_NOT_PENDING);
        }

        ItemDecision decision = body.execute();
        if (decision.mustRollBack()) {
            // effects exist only inside this transaction and the decision is not a recordable item outcome here
            return new Step(Status.UNKNOWN, decision, null, null, true);
        }
        String itemState = ledgerState(decision);
        if (itemState == null) {
            return new Step(Status.UNKNOWN, decision, null, null, true);
        }
        String reason = decision.outcome() == ItemDecision.Outcome.REJECTED ? decision.reason() : null;
        boolean moved = ledger.markItemOutcome(itemId, itemState, reason,
                decision.document() == null ? null : decision.document().getId(),
                decision.document() == null ? null : decision.document().getDocumentNumber());
        if (!moved) {
            // another writer finished the item: with effects written they must not commit
            return Step.stop(Status.ITEM_NOT_PENDING, decision);
        }
        ledger.insertItemOutcomeEvent(requestId, itemId, itemState);
        return new Step(Status.RECORDED, decision, itemState, reason, false);
    }

    /** The ledger state of a recordable decision; null for one that is retried or lost to a race (not recorded). */
    private static String ledgerState(ItemDecision decision) {
        return switch (decision.outcome()) {
            case QUEUED -> "QUEUED";
            case REQUEUED -> "REQUEUED";
            case IN_PROGRESS -> "IN_PROGRESS";
            case ALREADY_EXISTS -> "ALREADY_EXISTS";
            case REJECTED -> "REJECTED";
            case EXISTING_FAILED, LOST_RACE -> null;
        };
    }
}
