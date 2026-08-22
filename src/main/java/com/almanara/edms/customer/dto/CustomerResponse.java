package com.almanara.edms.customer.dto;



public record CustomerResponse(
    java.util.UUID id,
    String customerCode,
    String companyName,
    String country,
    String city,
    String address,
    String contactPerson,
    String email,
    String phone,
    String taxNumber,
    String preferredCurrency,
    String preferredPaymentTerms,
    String preferredIncoterm,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
