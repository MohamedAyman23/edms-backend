package com.almanara.edms.email.delivery;

/** Sends one email through a mail provider (Graph now; SMTP or others later). */
public interface EmailSender {

    /**
     * @return the provider's message id, or null when the provider does not return one
     * @throws EmailDeliveryException classified as retryable or permanent; any other exception counts as retryable
     */
    String send(OutgoingEmail email);

    /** Stored with the email, e.g. "GRAPH". */
    String provider();
}
