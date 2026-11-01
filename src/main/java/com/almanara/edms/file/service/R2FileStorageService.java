package com.almanara.edms.file.service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Object;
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
        String detectedType = validateFile(content, fileName, contentType);

        return put(content, fileName, buildStorageKey(pathPrefix, fileName), detectedType);
    }

    @Override
    public String newStorageKey(String pathPrefix, String fileName) {
        return buildStorageKey(pathPrefix, fileName);
    }

    /** The validation of {@link #uploadFile(MultipartFile, String)}, then the write under the given key. */
    @Override
    public FileUploadResponse uploadFileToKey(MultipartFile file, String storageKey) {
        validateFile(file);
        UploadValidation.requireKey(storageKey);
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            log.error("Failed to read file", e);
            throw new RuntimeException("Failed to read file: " + e.getMessage());
        }
        String detectedType = validateFile(content, file.getOriginalFilename(), file.getContentType());
        return put(content, file.getOriginalFilename(), storageKey, detectedType);
    }

    @Override
    public void validateUpload(MultipartFile file) {
        validateFile(file);
    }

    /** {@code app.r2.api-call-timeout}: the SDK gives up on a call, retries included, after it (R2Config). */
    @Override
    public Duration maxCallDuration() {
        return properties.getApiCallTimeout();
    }

    private FileUploadResponse put(byte[] content, String fileName, String storageKey, String contentType) {
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(properties.getBucketName())
                    .key(storageKey)
                    .contentType(contentType)
                    .build();

            PutObjectResponse response = r2Client.putObject(request, RequestBody.fromBytes(content));
            log.info("File uploaded to R2 ({} bytes)", content.length);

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
            log.info("File uploaded to R2 with a given key ({} bytes)", content.length);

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

            log.info("File downloaded from R2 ({} bytes)", metadata.contentLength());

            return new FileDownloadResponse(
                    response.asByteArray(),
                    extractFileName(storageKey),
                    metadata.contentType() != null ? metadata.contentType() : "application/octet-stream",
                    metadata.contentLength());
        } catch (NoSuchKeyException e) {
            log.error("R2 download failed: no object under the requested key");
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
            log.debug("Generated a presigned URL (expires in {}s)", expiry.getSeconds());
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
            log.info("File deleted from R2");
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

    // ==================== LISTING ====================

    @Override
    public List<String> listKeys(String prefix, Instant olderThan) {
        List<String> keys = new ArrayList<>();
        String continuationToken = null;
        try {
            do {
                ListObjectsV2Response page = r2Client.listObjectsV2(ListObjectsV2Request.builder()
                        .bucket(properties.getBucketName())
                        .prefix(prefix)
                        .continuationToken(continuationToken)
                        .build());
                for (S3Object object : page.contents()) {
                    if (object.lastModified() != null && object.lastModified().isBefore(olderThan)) {
                        keys.add(object.key());
                    }
                }
                continuationToken = Boolean.TRUE.equals(page.isTruncated()) ? page.nextContinuationToken() : null;
            } while (continuationToken != null);
        } catch (S3Exception e) {
            log.error("R2 listing failed: {}", e.getMessage());
            throw new RuntimeException("File listing failed: " + e.getMessage());
        }
        return keys;
    }

    // ==================== FILE URL ====================

    @Override
    public String getFileUrl(String storageKey) {
        return String.format("%s/%s/%s", properties.getEndpoint(), properties.getBucketName(), storageKey);
    }

    // ==================== PRIVATE HELPERS ====================

    private String validateFile(MultipartFile file) {
        return UploadValidation.validate(file, maxFileSize);
    }

    private String validateFile(byte[] content, String fileName, String contentType) {
        return UploadValidation.validate(content, fileName, contentType, maxFileSize);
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