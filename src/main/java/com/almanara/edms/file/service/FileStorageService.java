package com.almanara.edms.file.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;

public interface FileStorageService {
    FileUploadResponse uploadFile(MultipartFile file, String pathPrefix);
    FileUploadResponse uploadFile(byte[] content, String fileName, String contentType, String pathPrefix);
    FileUploadResponse uploadFileWithKey(byte[] content, String storageKey, String contentType); // Uploads a file with a specific storage key

    /**
     * The key {@link #uploadFile(MultipartFile, String)} would store a file named {@code fileName} under, with the same
     * format and sanitization; computed only, nothing is written. Lets a caller know the key before the write, so an
     * object written by a call that then fails can still be cleaned up.
     */
    String newStorageKey(String pathPrefix, String fileName);

    /**
     * {@link #uploadFile(MultipartFile, String)} under a key from {@link #newStorageKey}: the same validation
     * (emptiness, size, content-type allow-list) runs before anything is written.
     */
    FileUploadResponse uploadFileToKey(MultipartFile file, String storageKey);

    /**
     * The validation {@link #uploadFileToKey} runs before writing (emptiness, size, content-type allow-list, a file
     * name), on its own: a caller can refuse a file before it records or registers anything for it (L1). Throws
     * {@link IllegalArgumentException} for a file the store would refuse.
     */
    void validateUpload(MultipartFile file);

    /**
     * The real content type of an upload, from its magic bytes (not the client's claim); throws
     * {@link IllegalArgumentException} for unsupported or mismatched content. A default so every store (and fake)
     * shares one rule.
     */
    default String detectContentType(MultipartFile file) {
        return UploadValidation.detect(file);
    }

    /**
     * The longest one call to the store can take, retries included, after which it has returned or failed; zero for a
     * store without network calls. Callers size their leases from it (a write that may still be in flight is never
     * cleaned up as abandoned).
     */
    Duration maxCallDuration();
    FileDownloadResponse downloadFile(String storageKey);
    String generatePresignedUrl(String storageKey, Duration expiry);

    /**
     * A presigned download URL whose response carries {@code Content-Disposition: attachment} with
     * {@code downloadFileName} and the given content type (spec 015 FR-F08). A store that cannot override response
     * headers returns its plain presigned URL.
     */
    default String generatePresignedDownloadUrl(String storageKey, Duration expiry, String downloadFileName,
            String contentType) {
        return generatePresignedUrl(storageKey, expiry);
    }
    void deleteFile(String storageKey);
    boolean fileExists(String storageKey);
    String getFileUrl(String storageKey);

    /**
     * The keys of the stored objects under {@code prefix} (a folder such as {@code "signatures/"}) last modified
     * before {@code olderThan}; the whole listing is paged through, so the result can be large. Read-only.
     */
    List<String> listKeys(String prefix, Instant olderThan);
}