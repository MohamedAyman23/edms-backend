package com.almanara.edms.document.generated;

import com.almanara.edms.common.exception.ConflictException;

/**
 * No published template exists for the requested format (HTTP 409, like any {@link ConflictException}).
 * A distinct type lets the bulk generation tell this readiness failure from other conflicts; nothing else changes.
 */
public class NoPublishedTemplateException extends ConflictException {
    public NoPublishedTemplateException(String message) {
        super(message);
    }
}
