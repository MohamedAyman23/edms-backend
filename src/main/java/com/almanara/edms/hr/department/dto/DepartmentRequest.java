package com.almanara.edms.hr.department.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Create/update payload for a department.
 *
 * {@code code} is OPTIONAL. When null or blank, the service generates a
 * sequential code of the form DEPT-001, DEPT-002, ... using the shared
 * SequenceNumberService. When provided, the service validates uniqueness
 * and uses it as-is (trimmed).
 */
public record DepartmentRequest(
        @Size(max = 20) String code,
        @NotBlank @Size(max = 150) String name,
        @Size(max = 500) String description,
        UUID managerId
) {}