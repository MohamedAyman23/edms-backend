package com.almanara.edms.common.exception;

/**
 * The request is invalid (HTTP 400). Its message is written for the API client and is returned as is, so it must
 * never carry internal detail (class names, SQL, paths, library messages).
 *
 * <p>Extends {@link IllegalArgumentException} so code and tests that already handle that type keep working; a plain
 * {@code IllegalArgumentException} is answered with a generic message instead (BR-008).
 */
public class BadRequestException extends IllegalArgumentException {
    public BadRequestException(String message) {
        super(message);
    }

    public BadRequestException(String message, Throwable cause) {
        super(message, cause);
    }
}
