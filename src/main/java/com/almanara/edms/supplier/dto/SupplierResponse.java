package com.almanara.edms.supplier.dto;

public record SupplierResponse(
        java.util.UUID id,
        String supplierCode,
        String companyName,
        String address,
        String contactPerson,
        String phone,
        String email,
        String productsSupplied,
        String userStatus,
        java.time.Instant createdAt,
        java.time.Instant updatedAt,
        String createdBy,
        String updatedBy) {
}
