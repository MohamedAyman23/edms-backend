package com.almanara.edms.containertype.dto;



public record ContainerTypeResponse(
    java.util.UUID id,
    String code,
    String description,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
