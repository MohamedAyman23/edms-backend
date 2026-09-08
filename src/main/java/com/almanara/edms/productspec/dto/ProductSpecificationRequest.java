package com.almanara.edms.productspec.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record ProductSpecificationRequest(
        @NotBlank @Size(max = 50)
        String productCode,
        @Size(max = 50)
        String grade,
        @Size(max = 50)
        String size,
        @Size(max = 10)
        String cropYear,
        @Size(max = 20)
        String moisture,
        @Size(max = 20)
        String purity,
        @Size(max = 20)
        String brokenPercent,
        @Size(max = 200)
        String defects,
        @Size(max = 50)
        String color,
        @Size(max = 20)
        String brix,
        @Size(max = 50)
        String storageTemperature,
        @Size(max = 10)
        String userStatus
) {
}
