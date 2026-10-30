package com.almanara.edms.file.service;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.file.config.R2StorageProperties;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.exception.StorageObjectNotFoundException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

@Slf4j
@Service
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "app.file-storage.provider", havingValue = "r2", matchIfMissing = true)
@RequiredArgsConstructor
public class R2FileStorageService implements FileStorageService {

    private final S3Client r2Client;
    private final S3Presigner r2Presigner;
    private final R2StorageProperties properties;

    @Value("${app.file.max-size:10MB}")
    private DataSize maxFileSize;

    // ----- ALLOWED CONTENT TYPES (FIXED: added .xlsm MIME) -----
    private static final String[] ALLOWED_CONTENT_TYPES = {
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel",
            "application/vnd.ms-excel.sheet.macroEnabled.12",  // <-- .xlsm
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/octet-stream",
            "image/png",
            "image/jpeg"
    };

    // ==================== UPLOAD ====================

    @Override
    public FileUploadResponse uploadFile(MultipartFile file, String pathPrefix) {
        validateFile(file);
        try {
            return uploadFile(file.getBytes(), file.getOriginalFilename(), file.getContentType(), pathPrefix);
        } catch (IOException e) {
            log.error("Failed to read file", e);
            throw new RuntimeException("Failed to read file: " + e.getMessage());
        }
    }

    @Override
    public FileUploadResponse uploadFile(byte[] content, String fileName, String contentType, String pathPrefix) {
        validateFile(content, fileName, contentType);

        String storageKey = buildStorageKey(pathPrefix, fileName);
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(properties.getBucketName())
                    .key(storageKey)
                    .contentType(contentType)
                    .build();

            PutObjectResponse response = r2Client.putObject(request, RequestBody.fromBytes(content));
            log.info("File uploaded to R2: {} (ETag: {})", storageKey, response.eTag());

            return new FileUploadResponse(
                    fileName,
                    storageKey,
                    getFileUrl(storageKey),
                    contentType,
                    (long) content.length,
                    "Upload successful");
        } catch (S3Exception e) {
            log.error("R2 upload failed: {}", e.getMessage());
            throw new RuntimeException("File upload failed: " + e.getMessage());
        }
    }

    @Override
    public FileUploadResponse uploadFileWithKey(byte[] content, String storageKey, String contentType) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("File content cannot be empty");
        }
        if (storageKey == null || storageKey.isBlank()) {
            throw new IllegalArgumentException("Storage key cannot be empty");
        }
        if (content.length > maxFileSize.toBytes()) {
            throw new IllegalArgumentException("File size exceeds maximum allowed: " + maxFileSize.toMegabytes() + " MB");
        }

        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(properties.getBucketName())
                    .key(storageKey)
                    .contentType(contentType != null ? contentType : "application/octet-stream")
                    .build();

            PutObjectResponse response = r2Client.putObject(request, RequestBody.fromBytes(content));
            log.info("File uploaded with custom key: {} (ETag: {})", storageKey, response.eTag());

            String fileName = storageKey.contains("/") ? storageKey.substring(storageKey.lastIndexOf("/") + 1) : storageKey;
            return new FileUploadResponse(
                    fileName,
                    storageKey,
                    getFileUrl(storageKey),
                    contentType != null ? contentType : "application/octet-stream",
                    (long) content.length,
                    "Upload successful");
        } catch (S3Exception e) {
            log.error("R2 upload with custom key failed: {}", e.getMessage());
            throw new RuntimeException("File upload failed: " + e.getMessage());
        }
    }

    // ==================== DOWNLOAD ====================

    @Override
    public FileDownloadResponse downloadFile(String storageKey) {
        try {
            GetObjectRequest request = GetObjectRequest.builder()
                    .bucket(properties.getBucketName())
                    .key(storageKey)
                    .build();

            ResponseBytes<GetObjectResponse> response = r2Client.getObjectAsBytes(request);
            GetObjectResponse metadata = response.response();

            log.info("File downloaded from R2: {} ({} bytes)", storageKey, metadata.contentLength());

            return new FileDownloadResponse(
                    response.asByteArray(),
                    extractFileName(storageKey),
                    metadata.contentType() != null ? metadata.contentType() : "application/octet-stream",
                    metadata.contentLength());
        } catch (NoSuchKeyException e) {
            log.error("File not found: {}", storageKey);
            throw new StorageObjectNotFoundException(storageKey, e);
        } catch (S3Exception e) {
            log.error("R2 download failed: {}", e.getMessage());
            throw new RuntimeException("File download failed: " + e.getMessage());
        }
    }

    // ==================== PRESIGNED URL ====================

    @Override
    public String generatePresignedUrl(String storageKey, Duration expiry) {
        return presign(GetObjectRequest.builder()
                .bucket(properties.getBucketName())
                .key(storageKey)
                .build(), storageKey, expiry);
    }

    /** S3 response overrides ({@code response-content-disposition}, {@code response-content-type}) on the GET. */
    @Override
    public String generatePresignedDownloadUrl(String storageKey, Duration expiry, String downloadFileName,
            String contentType) {
        return presign(GetObjectRequest.builder()
                .bucket(properties.getBucketName())
                .key(storageKey)
                .responseContentDisposition(ContentDisposition.attachment().filename(downloadFileName).build()
                        .toString())
                .responseContentType(contentType)
                .build(), storageKey, expiry);
    }

    private String presign(GetObjectRequest getObjectRequest, String storageKey, Duration expiry) {
        try {
            GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                    .signatureDuration(expiry)
                    .getObjectRequest(getObjectRequest)
                    .build();

            PresignedGetObjectRequest presignedRequest = r2Presigner.presignGetObject(presignRequest);
            String url = presignedRequest.url().toString();
            log.debug("Generated presigned URL for {} (expires in {}s)", storageKey, expiry.getSeconds());
            return url;
        } catch (S3Exception e) {
            log.error("Failed to generate presigned URL: {}", e.getMessage());
            throw new RuntimeException("Failed to generate presigned URL: " + e.getMessage());
        }
    }

    // ==================== DELETE ====================

    @Override
    public void deleteFile(String storageKey) {
        try {
            DeleteObjectRequest request = DeleteObjectRequest.builder()
                    .bucket(properties.getBucketName())
                    .key(storageKey)
                    .build();

            r2Client.deleteObject(request);
            log.info("File deleted from R2: {}", storageKey);
        } catch (S3Exception e) {
            log.error("R2 delete failed: {}", e.getMessage());
            throw new RuntimeException("File delete failed: " + e.getMessage());
        }
    }

    // ==================== EXISTENCE CHECK ====================

    @Override
    public boolean fileExists(String storageKey) {
        try {
            HeadObjectRequest request = HeadObjectRequest.builder()
                    .bucket(properties.getBucketName())
                    .key(storageKey)
                    .build();

            r2Client.headObject(request);
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            // A HEAD response has no body, so a missing key may arrive as a bare 404. Anything else (throttling, an
            // outage, wrong credentials) says nothing about the object and must not be reported as "missing".
            if (e.statusCode() == 404) {
                return false;
            }
            log.error("Failed to check file existence: {}", e.getMessage());
            throw new RuntimeException("File existence check failed: " + e.getMessage(), e);
        }
    }

    // ==================== FILE URL ====================

    @Override
    public String getFileUrl(String storageKey) {
        return String.format("%s/%s/%s", properties.getEndpoint(), properties.getBucketName(), storageKey);
    }

    // ==================== PRIVATE HELPERS ====================

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File cannot be empty");
        }
        if (file.getSize() > maxFileSize.toBytes()) {
            throw new IllegalArgumentException(
                    "File size exceeds maximum allowed: " + maxFileSize.toMegabytes() + " MB");
        }
        String contentType = file.getContentType();
        if (contentType != null && !isAllowedContentType(contentType)) {
            throw new IllegalArgumentException(
                    "File type not allowed: " + contentType + ". Allowed: " + String.join(", ", ALLOWED_CONTENT_TYPES));
        }
    }

    private void validateFile(byte[] content, String fileName, String contentType) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("File content cannot be empty");
        }
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("File name cannot be empty");
        }
        if (content.length > maxFileSize.toBytes()) {
            throw new IllegalArgumentException(
                    "File size exceeds maximum allowed: " + maxFileSize.toMegabytes() + " MB");
        }
        if (contentType != null && !isAllowedContentType(contentType)) {
            throw new IllegalArgumentException(
                    "File type not allowed: " + contentType + ". Allowed: " + String.join(", ", ALLOWED_CONTENT_TYPES));
        }
    }

    private boolean isAllowedContentType(String contentType) {
        for (String allowed : ALLOWED_CONTENT_TYPES) {
            if (allowed.equalsIgnoreCase(contentType)) {
                return true;
            }
        }
        return false;
    }

    private String buildStorageKey(String pathPrefix, String fileName) {
        String sanitizedPrefix = pathPrefix != null && !pathPrefix.isEmpty()
                ? pathPrefix.replaceAll("^/+", "").replaceAll("/+$", "")
                : "";
        String uuid = UUID.randomUUID().toString();
        String extension = "";
        if (fileName != null && fileName.contains(".")) {
            extension = fileName.substring(fileName.lastIndexOf("."));
        }
        String rawName = fileName != null && fileName.contains(".")
                ? fileName.substring(0, fileName.lastIndexOf("."))
                : "file";
        String name = sanitizeFileNameComponent(rawName);
        String finalFileName = name + "_" + uuid + extension;

        if (sanitizedPrefix.isEmpty()) {
            return finalFileName;
        }
        return sanitizedPrefix + "/" + finalFileName;
    }

    private String sanitizeFileNameComponent(String name) {
        String cleaned = name.replaceAll("[/\\\\]", "_").replace("..", "_");
        return cleaned.isBlank() ? "file" : cleaned;
    }

    private String extractFileName(String storageKey) {
        if (storageKey == null)
            return "file";
        String[] parts = storageKey.split("/");
        return parts[parts.length - 1];
    }
}