package com.almanara.edms.document.engine.dto;

import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;

public record DocumentGenerationResponse(
    GeneratedDocumentResponse document,
    String message,
    String downloadUrl  // presigned URL or direct URL
) {}