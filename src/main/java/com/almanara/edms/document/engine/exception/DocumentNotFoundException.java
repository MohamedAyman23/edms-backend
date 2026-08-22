package com.almanara.edms.document.engine.exception;

import java.util.UUID;

public class DocumentNotFoundException extends RuntimeException {

        public DocumentNotFoundException(UUID documentId) {
                super("Document not found: " + documentId);
        }
}