package com.almanara.edms.document.engine.exception;

/**
 * Thrown when a template token reads a field or relation of a selected table that the document's selection does not
 * include, so the document would silently miss that data. A permanent failure: retrying reads the same selection.
 */
public class MissingTemplateDataException extends IllegalArgumentException {

    public MissingTemplateDataException(String message) {
        super(message);
    }
}
