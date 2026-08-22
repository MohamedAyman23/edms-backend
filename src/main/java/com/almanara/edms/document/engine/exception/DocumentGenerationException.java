package com.almanara.edms.document.engine.exception;

/**
 * Thrown for business-rule failures during document generation
 * (bad status, missing selections, unresolvable tables, missing
 * template) — distinct from unexpected/infrastructure failures so
 * a @ControllerAdvice can map it to a 400/409 instead of a 500.
 */
public class DocumentGenerationException extends RuntimeException {

        public DocumentGenerationException(String message) {
                super(message);
        }
}