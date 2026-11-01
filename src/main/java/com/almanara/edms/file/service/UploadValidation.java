package com.almanara.edms.file.service;

import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

/**
 * The upload rules every {@link FileStorageService} applies before writing an uploaded file: not empty, at most the
 * configured size, a content type from the allow-list (a missing content type is accepted, as before), and a file
 * name. Shared so the R2 and local stores refuse exactly the same files (L3).
 */
final class UploadValidation {

    // ----- ALLOWED CONTENT TYPES (FIXED: added .xlsm MIME) -----
    static final String[] ALLOWED_CONTENT_TYPES = {
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel",
            "application/vnd.ms-excel.sheet.macroEnabled.12",  // <-- .xlsm
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/octet-stream",
            "image/png",
            "image/jpeg"
    };

    private UploadValidation() {
    }

    /** The checks that need no file content: emptiness, declared size, content type, then a non-blank name. */
    static void validate(MultipartFile file, DataSize maxFileSize) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File cannot be empty");
        }
        if (file.getSize() > maxFileSize.toBytes()) {
            throw new IllegalArgumentException(
                    "File size exceeds maximum allowed: " + maxFileSize.toMegabytes() + " MB");
        }
        checkContentType(file.getContentType());
        checkFileName(file.getOriginalFilename());
    }

    static void validate(byte[] content, String fileName, String contentType, DataSize maxFileSize) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("File content cannot be empty");
        }
        checkFileName(fileName);
        if (content.length > maxFileSize.toBytes()) {
            throw new IllegalArgumentException(
                    "File size exceeds maximum allowed: " + maxFileSize.toMegabytes() + " MB");
        }
        checkContentType(contentType);
    }

    static void requireKey(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IllegalArgumentException("Storage key cannot be empty");
        }
    }

    private static void checkFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("File name cannot be empty");
        }
    }

    private static void checkContentType(String contentType) {
        if (contentType != null && !isAllowedContentType(contentType)) {
            throw new IllegalArgumentException(
                    "File type not allowed: " + contentType + ". Allowed: " + String.join(", ", ALLOWED_CONTENT_TYPES));
        }
    }

    private static boolean isAllowedContentType(String contentType) {
        for (String allowed : ALLOWED_CONTENT_TYPES) {
            if (allowed.equalsIgnoreCase(contentType)) {
                return true;
            }
        }
        return false;
    }
}
