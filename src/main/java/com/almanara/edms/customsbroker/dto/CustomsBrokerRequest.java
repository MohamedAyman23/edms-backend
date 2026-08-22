package com.almanara.edms.customsbroker.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record CustomsBrokerRequest(
        @NotBlank @Size(max = 200)
        String companyName,
        @Size(max = 300)
        String contactDetails
) {
}
