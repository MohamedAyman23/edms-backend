package com.almanara.edms.consignee.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record ConsigneeRequest(
        @NotBlank @Size(max = 200)
        String consigneeName,
        @Size(max = 500)
        String address,
        @Size(max = 100)
        String country,
        @Size(max = 300)
        String contactDetails
) {
}
