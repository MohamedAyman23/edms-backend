package com.almanara.edms.hr.employee.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO with enriched lookup names. The sensitive HR fields
 * (nationalId, baseSalary, bankName, bankAccount, socialInsuranceNumber) are
 * null for callers without EMPLOYEE_SENSITIVE_READ and omitted from the JSON.
 * Other fields:  {@code departmentName},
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
        @JsonInclude(JsonInclude.Include.NON_NULL) String nationalId,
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
        @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal baseSalary,
        String salaryCurrency,
        @JsonInclude(JsonInclude.Include.NON_NULL) String bankName,
        @JsonInclude(JsonInclude.Include.NON_NULL) String bankAccount,
        @JsonInclude(JsonInclude.Include.NON_NULL) String socialInsuranceNumber,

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