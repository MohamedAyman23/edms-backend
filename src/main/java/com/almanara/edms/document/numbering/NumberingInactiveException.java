package com.almanara.edms.document.numbering;

import com.almanara.edms.common.exception.ConflictException;

/**
 * The numbering configuration of a document type is deactivated (HTTP 409, like any {@link ConflictException}).
 * A distinct type lets the bulk generation tell this readiness failure from other conflicts; nothing else changes.
 */
public class NumberingInactiveException extends ConflictException {
    public NumberingInactiveException(String message) {
        super(message);
    }
}
