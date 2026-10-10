package com.almanara.edms.common.exception;

/**
 * The request conflicts with the current state of the resource (HTTP 409). Its message is written for the API
 * client and is returned as is, so it must never carry internal detail (class names, SQL, paths, library messages).
 *
 * <p>Extends {@link IllegalStateException} so code and tests that already handle that type keep working; a plain
 * {@code IllegalStateException} is answered with a generic message instead (BR-008).
 */
public class ConflictException extends IllegalStateException {
    public ConflictException(String message) {
        super(message);
    }

    public ConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
