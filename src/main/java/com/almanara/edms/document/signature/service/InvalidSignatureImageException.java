package com.almanara.edms.document.signature.service;

/**
 * Thrown when signature image bytes are not an acceptable PNG/JPEG (wrong content, mismatched type, unreadable or
 * too large). A permanent failure during generation: the same stored image fails the same way on every retry.
 */
public class InvalidSignatureImageException extends IllegalArgumentException {

    public InvalidSignatureImageException(String message) {
        super(message);
    }
}
