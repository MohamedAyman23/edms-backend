package com.almanara.edms.consignee.dto;



public record ConsigneeResponse(
    java.util.UUID id,
    String consigneeName,
    String address,
    String country,
    String contactDetails,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
