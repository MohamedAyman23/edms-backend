package com.almanara.edms.standardclause.dto;



public record StandardClauseResponse(
    java.util.UUID id,
    String title,
    String category,
    String content,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
