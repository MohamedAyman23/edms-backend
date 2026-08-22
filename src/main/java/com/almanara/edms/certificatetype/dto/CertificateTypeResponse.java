package com.almanara.edms.certificatetype.dto;



public record CertificateTypeResponse(
    java.util.UUID id,
    String name,
    String description,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
