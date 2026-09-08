package com.almanara.edms.paymentterm.dto;



public record PaymentTermResponse(
    java.util.UUID id,
    String name,
    String description,
    String userStatus,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
