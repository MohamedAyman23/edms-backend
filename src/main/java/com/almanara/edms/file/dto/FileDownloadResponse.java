package com.almanara.edms.file.dto;

public record FileDownloadResponse(
    byte[] content,
    String fileName,
    String contentType,
    long size
) {}