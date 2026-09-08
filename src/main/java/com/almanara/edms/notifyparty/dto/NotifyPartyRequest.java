package com.almanara.edms.notifyparty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record NotifyPartyRequest(
        @NotBlank @Size(max = 200)
        String notifyPartyName,
        @Size(max = 500)
        String address,
        @Size(max = 100)
        String country,
        @Size(max = 300)
        String contactDetails,
        String userStatus
) {
}
