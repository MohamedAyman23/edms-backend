package com.almanara.edms.email.delivery;

import java.util.Optional;
import java.util.UUID;

/**
 * The persistence and idempotency boundary of email delivery, implemented by the email module. Delivery is
 * at-least-once (outbox and broker can both redeliver), so the worker only sends what {@link #claim} hands out.
 */
public interface EmailDeliveryStore {

    /**
     * Atomically moves a QUEUED email to PROCESSING and returns it ready to send (attachments resolved), or empty when
     * this caller must not send it: unknown, already PROCESSING (another worker owns it), SENT or FAILED. A worker that
     * dies mid-send leaves the email PROCESSING; the store's recovery returns it to QUEUED after a lease.
     */
    Optional<OutgoingEmail> claim(UUID emailId);

    /** PROCESSING → QUEUED after a retryable failure, so the retry (or a later delivery) can claim it again. */
    void release(UUID emailId);

    /** PROCESSING → SENT, with the provider and its message id (may be null). */
    void markSent(UUID emailId, String provider, String providerMessageId);

    /** → FAILED with the reason. Must not override SENT. */
    void markFailed(UUID emailId, String reason);
}
