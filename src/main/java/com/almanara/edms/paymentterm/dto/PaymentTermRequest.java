package com.almanara.edms.paymentterm.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record PaymentTermRequest(
        @NotBlank @Size(max = 150)
        String name,
        @Size(max = 300)
        String description,
        String userStatus
) {
}
