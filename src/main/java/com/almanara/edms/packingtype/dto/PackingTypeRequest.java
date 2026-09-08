package com.almanara.edms.packingtype.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record PackingTypeRequest(
        @NotBlank @Size(max = 100)
        String name,
        @Size(max = 300)
        String description,
        String userStatus
) {
}
