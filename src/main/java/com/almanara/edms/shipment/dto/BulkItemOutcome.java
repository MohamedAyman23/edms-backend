package com.almanara.edms.shipment.dto;

/** Per-item outcome of a bulk document generation request (spec 011 OUT). */
public enum BulkItemOutcome {
    /** A new document was created and queued. */
    QUEUED,
    /** A FAILED document was queued again. */
    REQUEUED,
    /** The existing document is PROCESSING, or a concurrent retry won the optimistic lock. */
    IN_PROGRESS,
    /** An active, non-cancelled, non-FAILED document of that type already exists. */
    ALREADY_EXISTS,
    /** Deterministic rejection; {@code reason} names the cause. Consumes no document number. */
    REJECTED,
    /** Unexpected error; the item's transaction rolled back. */
    FAILED_TO_QUEUE
}
