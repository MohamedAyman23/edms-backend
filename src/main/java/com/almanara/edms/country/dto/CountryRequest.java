package com.almanara.edms.country.dto;

import com.almanara.edms.common.entity.UserStatus;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record CountryRequest(
        @NotBlank @Size(max = 100)
        String name,
        @NotBlank @Size(max = 3)
        String isoCode,
        UserStatus userStatus

) {
}
