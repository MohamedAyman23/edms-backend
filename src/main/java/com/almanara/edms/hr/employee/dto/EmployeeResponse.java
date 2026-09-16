package com.almanara.edms.hr.employee.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO with enriched lookup names. {@code departmentName},
 * {@code positionName}, {@code managerName}, and {@code username} are
 * populated by EmployeeService.enrich(...) using batched IN-queries —
 * the mapper leaves them null.
 */
public record EmployeeResponse(
        UUID id,
        String employeeCode,

        // Personal
        String firstName,
        String lastName,
        String fullNameAr,
        String nationalId,
        LocalDate dateOfBirth,
        String gender,
        String nationality,
        String maritalStatus,
        String phone,
        String email,
        String address,
        String emergencyContactName,
        String emergencyContactPhone,

        // Employment
        LocalDate hireDate,
        String employmentType,
        LocalDate contractEndDate,
        LocalDate probationEndDate,
        UUID departmentId,
        String departmentName,
        UUID positionId,
        String positionName,
        UUID managerId,
        String managerName,
        String workLocation,

        // Financial
        BigDecimal baseSalary,
        String salaryCurrency,
        String bankName,
        String bankAccount,
        String socialInsuranceNumber,

        // System access
        UUID userId,
        String username,

        // Status
        String status,
        LocalDate terminationDate,
        String terminationReason,

        // Standard
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy
) {}