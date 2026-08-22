package com.almanara.edms.common.exception;

/**
 * Thrown when a document status transition is not allowed by business rules.
 * For example, trying to change a CANCELLED document to ISSUED.
 */
public class InvalidStateTransitionException extends RuntimeException {

    public InvalidStateTransitionException(String message) {
        super(message);
    }

    public InvalidStateTransitionException(String message, Throwable cause) {
        super(message, cause);
    }
}