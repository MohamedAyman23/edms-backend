package com.almanara.edms.document.engine.exception;

/**
 * Thrown when a template exceeds a resource limit (unsafe ZIP, over-long or too deeply nested formula, a template
 * too large to render). A permanent failure: the same template will fail the same way on every retry.
 */
public class TemplateResourceLimitException extends IllegalArgumentException {

    public TemplateResourceLimitException(String message) {
        super(message);
    }

    public TemplateResourceLimitException(String message, Throwable cause) {
        super(message, cause);
    }
}
