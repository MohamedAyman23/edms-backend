package com.almanara.edms.security.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * The auth throttle could not count the attempt (security Redis down or answering unexpectedly). Fail closed: the
 * request is refused with 503. A {@link ResponseStatusException}, so it needs no handler of its own.
 */
public class ThrottleUnavailableException extends ResponseStatusException {

    public ThrottleUnavailableException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "Service temporarily unavailable, please try again", cause);
    }
}
