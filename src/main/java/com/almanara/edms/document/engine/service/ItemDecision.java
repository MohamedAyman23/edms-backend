package com.almanara.edms.document.engine.service;

import com.almanara.edms.document.generated.entity.GeneratedDocument;

/**
 * What the bulk item executor decided for one item (spec 011, plan B.0.6, B.0.12 item 3). It is data only: the
 * executor writes no ledger rows and marks no transaction; the caller (the owner of the runner's body) decides what
 * to commit, roll back or record from it.
 *
 * @param reason         the Spec 011 reason code for {@code REJECTED}, else null
 * @param document       the document queued, found or retried; null when none applies
 * @param refreshed      a retry replaced the document's snapshot
 * @param effectsWritten the body may have written business effects (a number, a snapshot, a document row) that exist
 *                       only inside the open transaction; false when nothing but reads and the shipment lock happened
 */
public record ItemDecision(Outcome outcome, String reason, GeneratedDocument document, boolean refreshed,
        boolean effectsWritten) {

    public enum Outcome {
        QUEUED, REQUEUED, IN_PROGRESS, ALREADY_EXISTS,
        /** The locked re-check found a FAILED document: it is retried, never duplicated (DUP). */
        EXISTING_FAILED,
        REJECTED,
        /** A retry lost an optimistic-lock race; the document belongs to the winner. */
        LOST_RACE
    }

    static ItemDecision rejected(String reason, boolean effectsWritten) {
        return new ItemDecision(Outcome.REJECTED, reason, null, false, effectsWritten);
    }

    /** Effects may commit only when the item queued something; any other outcome that wrote effects must roll back. */
    public boolean mustRollBack() {
        return effectsWritten && outcome != Outcome.QUEUED && outcome != Outcome.REQUEUED;
    }
}
