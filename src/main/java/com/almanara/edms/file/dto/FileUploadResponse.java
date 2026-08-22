package com.almanara.edms.file.dto;

public record FileUploadResponse(
    String fileName,
    String storageKey,
    String fileUrl,
    String contentType,
    long size,
    String message
) {}