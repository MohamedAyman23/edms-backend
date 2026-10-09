package com.almanara.edms.security.dto;

import jakarta.validation.constraints.NotNull;

/**
 * Body of PATCH /users/{id}/status.
 * <ul>
 * <li>ENABLED  – enabled and unlocked (can sign in)</li>
 * <li>DISABLED – enabled = false (cannot sign in)</li>
 * <li>LOCKED   – accountNonLocked = false (cannot sign in)</li>
 * </ul>
 */
public record UserStatusRequest(@NotNull AccountStatus status) {

    public enum AccountStatus {
        ENABLED, DISABLED, LOCKED
    }
}
