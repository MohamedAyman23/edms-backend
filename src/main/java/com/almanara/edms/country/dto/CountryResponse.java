package com.almanara.edms.country.dto;



public record CountryResponse(
    java.util.UUID id,
    String name,
    String isoCode,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
