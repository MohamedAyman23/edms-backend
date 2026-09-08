package com.almanara.edms.productspec.dto;

public record ProductSpecificationResponse(
        java.util.UUID id,
        String productCode,
        String grade,
        String size,
        String cropYear,
        String moisture,
        String purity,
        String brokenPercent,
        String defects,
        String color,
        String brix,
        String storageTemperature,
        String userStatus,
        java.time.Instant createdAt,
        java.time.Instant updatedAt,
        String createdBy,
        String updatedBy) {
}
