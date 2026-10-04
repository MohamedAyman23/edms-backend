package com.almanara.edms.document.engine.exception;

/**
 * Thrown when a finished generation finds its document no longer generating (cancelled, deleted or otherwise moved
 * out of PROCESSING while it rendered): the result is discarded and the document is left as it is. Not a failure of
 * the generation, so it is neither retried nor marked FAILED.
 */
public class GenerationSupersededException extends RuntimeException {

    public GenerationSupersededException(String message) {
        super(message);
    }
}
