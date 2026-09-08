package com.almanara.edms.inspectioncompany.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record InspectionCompanyRequest(
        @NotBlank @Size(max = 200)
        String name,
        @Size(max = 300)
        String contactDetails,
        String userStatus
) {
}
