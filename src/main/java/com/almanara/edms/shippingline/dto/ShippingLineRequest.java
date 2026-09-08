package com.almanara.edms.shippingline.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record ShippingLineRequest(
        @NotBlank @Size(max = 200)
        String companyName,
        @Size(max = 150)
        String contact,
        @Size(max = 200)
        String website,
        @Size(max = 10)
        String userStatus
) {
}
