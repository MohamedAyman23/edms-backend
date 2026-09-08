package com.almanara.edms.freightforwarder.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record FreightForwarderRequest(
        @NotBlank @Size(max = 200)
        String companyName,
        @Size(max = 150)
        String contactPerson,
        @Size(max = 150)
        String email,
        @Size(max = 50)
        String phone,
        String userStatus
) {
}
