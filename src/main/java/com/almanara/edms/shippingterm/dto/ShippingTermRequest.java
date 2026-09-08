package com.almanara.edms.shippingterm.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record ShippingTermRequest(
        @NotBlank @Size(max = 100)
        String name,
        @Size(max = 300)
        String description,
        @Size(max = 10)
        String userStatus
) {
}
