package com.almanara.edms.document.engine.exception;

/**
 * Thrown when a document selection references rows that no longer exist or are inactive. A permanent failure:
 * retrying cannot bring the rows back.
 */
public class MissingSelectedRowsException extends IllegalArgumentException {

    public MissingSelectedRowsException(String message) {
        super(message);
    }
}
