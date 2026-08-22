package com.almanara.edms.file.service;

import java.time.Duration;

import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;

public interface FileStorageService {
    FileUploadResponse uploadFile(MultipartFile file, String pathPrefix);
    FileUploadResponse uploadFile(byte[] content, String fileName, String contentType, String pathPrefix);
    FileDownloadResponse downloadFile(String storageKey);
    String generatePresignedUrl(String storageKey, Duration expiry);
    void deleteFile(String storageKey);
    boolean fileExists(String storageKey);
    String getFileUrl(String storageKey);
}