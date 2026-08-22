package com.almanara.edms.containertype.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record ContainerTypeRequest(
        @NotBlank @Size(max = 20)
        String code,
        @Size(max = 200)
        String description
) {
}
