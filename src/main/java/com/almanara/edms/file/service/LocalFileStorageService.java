package com.almanara.edms.file.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.exception.StorageObjectNotFoundException;

import lombok.extern.slf4j.Slf4j;

/**
 * Stores files on the local disk instead of Cloudflare R2. Selected with
 * {@code app.file-storage.provider=local}; meant for development and tests so that trying out
 * uploads never writes to the shared bucket. R2 stays the default.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "app.file-storage.provider", havingValue = "local")
public class LocalFileStorageService implements FileStorageService {

    private final Path root;
    private final DataSize maxFileSize;

    /** With the default size limit (10 MB), for tests and tools that only need a root. */
    public LocalFileStorageService(String root) {
        this(root, DataSize.ofMegabytes(10));
    }

    @Autowired
    public LocalFileStorageService(@Value("${app.file-storage.local-root:./local-storage}") String root,
            @Value("${app.file.max-size:10MB}") DataSize maxFileSize) {
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.maxFileSize = maxFileSize;
        log.warn("File storage: LOCAL disk at {} (not R2)", this.root);
    }

    @Override
    public FileUploadResponse uploadFile(MultipartFile file, String pathPrefix) {
        try {
            return uploadFile(file.getBytes(), file.getOriginalFilename(), file.getContentType(), pathPrefix);
        } catch (IOException e) {
            throw new RuntimeException("Failed to read file: " + e.getMessage(), e);
        }
    }

    @Override
    public FileUploadResponse uploadFile(byte[] content, String fileName, String contentType, String pathPrefix) {
        // L3: the same checks as R2FileStorageService.uploadFile
        String detectedType = UploadValidation.validate(content, fileName, contentType, maxFileSize);
        return uploadFileWithKey(content, newStorageKey(pathPrefix, fileName), detectedType,
                fileName == null ? "file" : fileName);
    }

    @Override
    public String newStorageKey(String pathPrefix, String fileName) {
        String prefix = pathPrefix == null ? "" : pathPrefix.replaceAll("^/+", "").replaceAll("/+$", "");
        String name = fileName == null ? "file" : fileName;
        int dot = name.lastIndexOf('.');
        String base = (dot > 0 ? name.substring(0, dot) : name).replaceAll("[^A-Za-z0-9._-]", "_");
        String extension = dot > 0 ? name.substring(dot) : "";
        return (prefix.isEmpty() ? "" : prefix + "/") + base + "_" + UUID.randomUUID() + extension;
    }

    /**
     * The same checks as R2 (L3), and a key that is a relative path inside the root, before anything is written; the
     * other upload methods keep their previous, unchecked behaviour.
     */
    @Override
    public FileUploadResponse uploadFileToKey(MultipartFile file, String storageKey) {
        UploadValidation.validate(file, maxFileSize);
        UploadValidation.requireKey(storageKey);
        resolve(storageKey);
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new RuntimeException("Failed to read file: " + e.getMessage(), e);
        }
        String detectedType = UploadValidation.validate(content, file.getOriginalFilename(), file.getContentType(),
                maxFileSize);
        return uploadFileWithKey(content, storageKey, detectedType, file.getOriginalFilename());
    }

    @Override
    public void validateUpload(MultipartFile file) {
        UploadValidation.validate(file, maxFileSize);
    }

    /** Local writes are synchronous: once a call returned or threw, nothing of it is still in flight. */
    @Override
    public Duration maxCallDuration() {
        return Duration.ZERO;
    }

    @Override
    public FileUploadResponse uploadFileWithKey(byte[] content, String storageKey, String contentType) {
        String name = storageKey.contains("/") ? storageKey.substring(storageKey.lastIndexOf('/') + 1) : storageKey;
        return uploadFileWithKey(content, storageKey, contentType, name);
    }

    private FileUploadResponse uploadFileWithKey(byte[] content, String storageKey, String contentType, String fileName) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("File content cannot be empty");
        }
        try {
            Path target = resolve(storageKey);
            Files.createDirectories(target.getParent());
            Files.write(target, content);
            return new FileUploadResponse(fileName, storageKey, getFileUrl(storageKey),
                    contentType != null ? contentType : "application/octet-stream", content.length, "Upload successful");
        } catch (IOException e) {
            throw new RuntimeException("File upload failed: " + e.getMessage(), e);
        }
    }

    @Override
    public FileDownloadResponse downloadFile(String storageKey) {
        try {
            byte[] bytes = Files.readAllBytes(resolve(storageKey));
            String name = storageKey.substring(storageKey.lastIndexOf('/') + 1);
            return new FileDownloadResponse(bytes, name, "application/octet-stream", bytes.length);
        } catch (NoSuchFileException e) {
            throw new StorageObjectNotFoundException(storageKey, e);
        } catch (IOException e) {
            throw new RuntimeException("File not found: " + storageKey, e);
        }
    }

    @Override
    public String generatePresignedUrl(String storageKey, Duration expiry) {
        return getFileUrl(storageKey);
    }

    @Override
    public void deleteFile(String storageKey) {
        try {
            Files.deleteIfExists(resolve(storageKey));
        } catch (IOException e) {
            throw new RuntimeException("File delete failed: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean fileExists(String storageKey) {
        return Files.exists(resolve(storageKey));
    }

    /** Walks the files under the root whose key starts with {@code prefix}; keys use '/' on every platform. */
    @Override
    public List<String> listKeys(String prefix, Instant olderThan) {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> {
                        try {
                            return Files.getLastModifiedTime(path).toInstant().isBefore(olderThan);
                        } catch (IOException e) {
                            return false;
                        }
                    })
                    .map(path -> root.relativize(path).toString().replace('\\', '/'))
                    .filter(key -> prefix == null || key.startsWith(prefix))
                    .toList();
        } catch (NoSuchFileException e) {
            return List.of();
        } catch (IOException e) {
            throw new RuntimeException("File listing failed: " + e.getMessage(), e);
        }
    }

    @Override
    public String getFileUrl(String storageKey) {
        return resolve(storageKey).toUri().toString();
    }

    /** Resolves a key under the root, refusing anything that escapes it or names the root itself. */
    private Path resolve(String storageKey) {
        Path path = root.resolve(storageKey).normalize();
        if (!path.startsWith(root) || path.equals(root)) {
            throw new IllegalArgumentException("Invalid storage key: " + storageKey);
        }
        return path;
    }
}
