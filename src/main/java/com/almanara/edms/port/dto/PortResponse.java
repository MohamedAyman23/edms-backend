package com.almanara.edms.port.dto;



public record PortResponse(
    java.util.UUID id,
    String name,
    String country,
    String unlocode,
    String portType,
    String userStatus,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
