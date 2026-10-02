package com.almanara.edms.security.dto;

import jakarta.validation.constraints.NotBlank;

public record RefreshRequest(@NotBlank String refreshToken) {
    /** Never let the token reach logs via the default record toString(). */
    @Override
    public String toString() {
        return "RefreshRequest[refreshToken=***]";
    }
}