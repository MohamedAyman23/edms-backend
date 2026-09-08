package com.almanara.edms.incoterm.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record IncotermRequest(
        @NotBlank @Size(max = 5)
        String code,
        @NotBlank @Size(max = 150)
        String name,
        String userStatus
) {
}
