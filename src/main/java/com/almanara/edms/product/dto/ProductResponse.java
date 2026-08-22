package com.almanara.edms.product.dto;



public record ProductResponse(
    java.util.UUID id,
    String productCode,
    String productName,
    String category,
    String hsCode,
    String countryOfOrigin,
    String brand,
    String defaultPacking,
    String unitOfMeasure,
    String description,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
