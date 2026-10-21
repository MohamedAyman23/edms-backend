package com.almanara.edms.document.engine.service;

import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.RetryResult;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;

/** Builders of the executor's {@link ItemDecision} for the orchestrator tests (the executor itself is mocked there). */
final class BulkTestSupport {

    private BulkTestSupport() {
    }

    /**
     * {@code created=true}: the item queued {@code document}; otherwise the locked re-check found it, and the decision
     * is the one the executor gives for its status (a FAILED document is to be retried).
     */
    static ItemDecision created(GeneratedDocument document, boolean created) {
        if (created) {
            return new ItemDecision(ItemDecision.Outcome.QUEUED, null, document, false, true);
        }
        ItemDecision.Outcome outcome = document.getStatus() == DocumentStatus.PROCESSING
                ? ItemDecision.Outcome.IN_PROGRESS
                : document.getStatus() == DocumentStatus.FAILED ? ItemDecision.Outcome.EXISTING_FAILED
                        : ItemDecision.Outcome.ALREADY_EXISTS;
        return new ItemDecision(outcome, null, document, false, true);
    }

    /** The decision the executor's {@code decideRetry} derives from a retry result. */
    static ItemDecision retry(RetryResult.Status status, GeneratedDocument document, boolean refreshed, String reason) {
        return switch (status) {
            case REQUEUED -> new ItemDecision(ItemDecision.Outcome.REQUEUED, null, document, refreshed, true);
            case IN_PROGRESS -> new ItemDecision(ItemDecision.Outcome.IN_PROGRESS, null, document, false, false);
            case ALREADY_EXISTS -> new ItemDecision(ItemDecision.Outcome.ALREADY_EXISTS, null, document, false, false);
            // the real executor rolls a rejected retry back (it also covers a rollback-only mark, FX-03)
            case REJECTED -> new ItemDecision(ItemDecision.Outcome.REJECTED, reason, document, false, true);
            case LOST_RACE -> new ItemDecision(ItemDecision.Outcome.LOST_RACE, null, null, false, true);
        };
    }

    /** The result the executor's {@code decideRetry} was derived from (for the executor's own tests). */
    static RetryResult retryResult(ItemDecision decision) {
        RetryResult.Status status = switch (decision.outcome()) {
            case REQUEUED -> RetryResult.Status.REQUEUED;
            case IN_PROGRESS -> RetryResult.Status.IN_PROGRESS;
            case ALREADY_EXISTS -> RetryResult.Status.ALREADY_EXISTS;
            case REJECTED -> RetryResult.Status.REJECTED;
            case LOST_RACE -> RetryResult.Status.LOST_RACE;
            default -> throw new IllegalStateException("Not a retry decision: " + decision.outcome());
        };
        return new RetryResult(status, decision.document(), decision.refreshed(), decision.reason());
    }
}
