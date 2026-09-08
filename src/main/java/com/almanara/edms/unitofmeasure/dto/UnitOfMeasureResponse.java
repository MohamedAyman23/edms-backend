package com.almanara.edms.unitofmeasure.dto;

public record UnitOfMeasureResponse(
        java.util.UUID id,
        String code,
        String name,
        String userStatus,
        java.time.Instant createdAt,
        java.time.Instant updatedAt,
        String createdBy,
        String updatedBy) {
}
