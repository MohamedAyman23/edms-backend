package com.almanara.edms.file.exception;

/**
 * The storage has no object under the key (as opposed to a storage failure, which may be transient). Retrying cannot
 * make the object appear, so document generation treats it as a permanent failure (E2E-F12).
 */
public class StorageObjectNotFoundException extends RuntimeException {

    public StorageObjectNotFoundException(String storageKey, Throwable cause) {
        super("File not found: " + storageKey, cause);
    }
}
