package com.almanara.edms.shippingmark.dto;



public record ShippingMarkTemplateResponse(
    java.util.UUID id,
    String name,
    String customerCode,
    String content,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
