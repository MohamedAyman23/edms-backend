package com.almanara.edms.hr.department.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO. {@code managerName} is populated by the service via a
 * single batched lookup — never by the mapper, which has no access to
 * the Employee repository.
 */
public record DepartmentResponse(
        UUID id,
        String code,
        String name,
        String description,
        UUID managerId,
        String managerName,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy
) {}