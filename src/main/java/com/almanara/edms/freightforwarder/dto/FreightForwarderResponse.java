package com.almanara.edms.freightforwarder.dto;



public record FreightForwarderResponse(
    java.util.UUID id,
    String companyName,
    String contactPerson,
    String email,
    String phone,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
