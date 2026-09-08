package com.almanara.edms.company.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record CompanyRequest(
        @NotBlank @Size(max = 200)
        String companyName,
        @Size(max = 500)
        String address,
        @Size(max = 50)
        String phone,
        @Size(max = 150)
        String email,
        @Size(max = 200)
        String website,
        @Size(max = 100)
        String taxRegistrationNo,
        @Size(max = 100)
        String commercialRegistrationNo,
        @Size(max = 100)
        String exportRegistrationNo,
        @Size(max = 500)
        String logoUrl,
        @Size(max = 10)
        String userStatus
) {
}
