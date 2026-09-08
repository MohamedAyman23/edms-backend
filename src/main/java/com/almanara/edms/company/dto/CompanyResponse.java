package com.almanara.edms.company.dto;



public record CompanyResponse(
    java.util.UUID id,
    String companyName,
    String address,
    String phone,
    String email,
    String website,
    String taxRegistrationNo,
    String commercialRegistrationNo,
    String exportRegistrationNo,
    String logoUrl,
    String userStatus,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
