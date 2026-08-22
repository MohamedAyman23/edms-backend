package com.almanara.edms.shippingline.dto;



public record ShippingLineResponse(
    java.util.UUID id,
    String companyName,
    String contact,
    String website,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
