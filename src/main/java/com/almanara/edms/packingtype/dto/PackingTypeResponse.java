package com.almanara.edms.packingtype.dto;



public record PackingTypeResponse(
    java.util.UUID id,
    String name,
    String description,
    String userStatus,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
