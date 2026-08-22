package com.almanara.edms.incoterm.dto;



public record IncotermResponse(
    java.util.UUID id,
    String code,
    String name,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
