package com.almanara.edms.security.dto;

import java.util.Set;
import java.util.UUID;

public record AuthResponse(
        UUID id,
        String username,
        String email,
        String fullName,
        Set<String> roles,
        Set<String> permissions,
        String accessToken,
        String refreshToken,
        String tokenType) {
    public AuthResponse(UUID id, String username, String email, String fullName,
            Set<String> roles, Set<String> permissions,
            String accessToken, String refreshToken) {
        this(id, username, email, fullName, roles, permissions, accessToken, refreshToken, "Bearer");
    }
}