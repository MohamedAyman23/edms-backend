package com.almanara.edms.email.delivery;

/**
 * A failed send, classified by whether trying again can succeed: retryable (throttling, provider or network outage)
 * goes through the worker's retry and then the DLQ; permanent (a rejected request) marks the email FAILED at once.
 */
public class EmailDeliveryException extends RuntimeException {

    private final boolean retryable;

    public EmailDeliveryException(String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
    }

    public static EmailDeliveryException retryable(String message, Throwable cause) {
        return new EmailDeliveryException(message, true, cause);
    }

    public static EmailDeliveryException permanent(String message, Throwable cause) {
        return new EmailDeliveryException(message, false, cause);
    }

    public boolean isRetryable() {
        return retryable;
    }
}
