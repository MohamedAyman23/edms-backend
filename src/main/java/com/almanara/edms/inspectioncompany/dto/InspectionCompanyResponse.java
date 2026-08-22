package com.almanara.edms.inspectioncompany.dto;



public record InspectionCompanyResponse(
    java.util.UUID id,
    String name,
    String contactDetails,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
