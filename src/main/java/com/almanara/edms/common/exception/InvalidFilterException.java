package com.almanara.edms.common.exception;

/** Thrown when a request tries to filter or sort on a field that is not whitelisted for that resource. */
public class InvalidFilterException extends RuntimeException {
    public InvalidFilterException(String message) {
        super(message);
    }
}
