package com.almanara.edms.unitofmeasure.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record UnitOfMeasureRequest(
        @NotBlank @Size(max = 10)
        String code,
        @NotBlank @Size(max = 100)
        String name,
        @Size(max = 10)
        String userStatus
) {
}
