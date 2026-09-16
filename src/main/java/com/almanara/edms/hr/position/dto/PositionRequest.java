package com.almanara.edms.hr.position.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Create/update payload for a position.
 *
 * {@code code} is OPTIONAL. When null or blank, the service generates a
 * sequential code of the form POS-001, POS-002, ... using the shared
 * SequenceNumberService.
 */
public record PositionRequest(
        @Size(max = 20) String code,
        @NotBlank @Size(max = 150) String name,
        @Size(max = 500) String description,
        @Size(max = 20) String grade
) {}