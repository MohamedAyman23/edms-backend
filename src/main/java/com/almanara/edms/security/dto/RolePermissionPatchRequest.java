package com.almanara.edms.security.dto;

import java.util.Set;
import java.util.UUID;

public record RolePermissionPatchRequest(
    Set<UUID> add,
    Set<UUID> remove
) {}