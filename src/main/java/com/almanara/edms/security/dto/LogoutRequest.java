package com.almanara.edms.security.dto;

public record LogoutRequest(String refreshToken) {
    @Override
    public String toString() {
        return "LogoutRequest[refreshToken=***]";
    }
}