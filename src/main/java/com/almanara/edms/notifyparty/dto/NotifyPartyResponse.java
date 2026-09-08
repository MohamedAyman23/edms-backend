package com.almanara.edms.notifyparty.dto;



public record NotifyPartyResponse(
    java.util.UUID id,
    String notifyPartyName,
    String address,
    String country,
    String contactDetails,
    String userStatus,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
