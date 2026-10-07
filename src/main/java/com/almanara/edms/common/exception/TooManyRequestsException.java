package com.almanara.edms.common.exception;

import lombok.Getter;

/** Rate limit exceeded: answered with 429 and a Retry-After header (seconds). */
@Getter
public class TooManyRequestsException extends RuntimeException {

    private final long retryAfterSeconds;

    public TooManyRequestsException(String message, long retryAfterSeconds) {
        super(message);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }
}
