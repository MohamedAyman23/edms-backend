package com.almanara.edms.customsbroker.dto;



public record CustomsBrokerResponse(
    java.util.UUID id,
    String companyName,
    String contactDetails,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
