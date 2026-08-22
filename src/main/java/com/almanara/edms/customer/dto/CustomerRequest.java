package com.almanara.edms.customer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CustomerRequest(
        // customerCode is now optional – service will auto-generate if not provided
        @Size(max = 50)
        String customerCode,

        @NotBlank @Size(max = 200)
        String companyName,

        @Size(max = 100)
        String country,

        @Size(max = 100)
        String city,

        @Size(max = 500)
        String address,

        @Size(max = 150)
        String contactPerson,

        @Size(max = 150)
        String email,

        @Size(max = 50)
        String phone,

        @Size(max = 100)
        String taxNumber,

        @Size(max = 10)
        String preferredCurrency,

        @Size(max = 100)
        String preferredPaymentTerms,

        @Size(max = 10)
        String preferredIncoterm
) {
}