package com.almanara.edms.file.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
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

    public LocalFileStorageService(@Value("${app.file-storage.local-root:./local-storage}") String root) {
        this.root = Path.of(root).toAbsolutePath().normalize();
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
        String prefix = pathPrefix == null ? "" : pathPrefix.replaceAll("^/+", "").replaceAll("/+$", "");
        String name = fileName == null ? "file" : fileName;
        int dot = name.lastIndexOf('.');
        String base = (dot > 0 ? name.substring(0, dot) : name).replaceAll("[^A-Za-z0-9._-]", "_");
        String extension = dot > 0 ? name.substring(dot) : "";
        String key = (prefix.isEmpty() ? "" : prefix + "/") + base + "_" + UUID.randomUUID() + extension;
        return uploadFileWithKey(content, key, contentType, name);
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

    @Override
    public String getFileUrl(String storageKey) {
        return resolve(storageKey).toUri().toString();
    }

    /** Resolves a key under the root, refusing anything that escapes it. */
    private Path resolve(String storageKey) {
        Path path = root.resolve(storageKey).normalize();
        if (!path.startsWith(root)) {
            throw new IllegalArgumentException("Invalid storage key: " + storageKey);
        }
        return path;
    }
}
