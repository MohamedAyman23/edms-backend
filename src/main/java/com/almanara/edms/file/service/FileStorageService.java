package com.almanara.edms.file.service;

import java.time.Duration;

import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;

public interface FileStorageService {
    FileUploadResponse uploadFile(MultipartFile file, String pathPrefix);
    FileUploadResponse uploadFile(byte[] content, String fileName, String contentType, String pathPrefix);
    FileUploadResponse uploadFileWithKey(byte[] content, String storageKey, String contentType); // Uploads a file with a specific storage key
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
}