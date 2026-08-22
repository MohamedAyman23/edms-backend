package com.almanara.edms.reporting.dto;

import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;

public record RecentDocumentResponse(
        GeneratedDocumentResponse document,
        long timeAgoMinutes) {
}