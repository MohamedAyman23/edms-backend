package com.almanara.edms.hr.employee.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Create/update payload for an employee.
 *
 * {@code employeeCode} is OPTIONAL on create. When null or blank, the
 * service generates a sequential code of the form EMP-001, EMP-002, ...
 * On update, {@code employeeCode} is ignored — codes are immutable once
 * assigned (historical documents and audit logs reference them).
 *
 * The {@code createLogin} flag (create-only) tells the service whether
 * to ALSO create a User row for this employee. When false, the employee
 * exists without a system login.
 */
public record EmployeeRequest(
        // Auto-generated if blank — format EMP-001, EMP-002, ...
        @Size(max = 20) String employeeCode,

        // Personal
        @NotBlank @Size(max = 100) String firstName,
        @NotBlank @Size(max = 100) String lastName,
        @Size(max = 200) String fullNameAr,
        @Size(max = 50) String nationalId,
        LocalDate dateOfBirth,
        @Size(max = 10) String gender,
        @Size(max = 100) String nationality,
        @Size(max = 20) String maritalStatus,
        @Size(max = 50) String phone,
        @Email @Size(max = 150) String email,
        @Size(max = 500) String address,
        @Size(max = 150) String emergencyContactName,
        @Size(max = 50) String emergencyContactPhone,

        // Employment
        @NotNull LocalDate hireDate,
        @Size(max = 20) String employmentType,
        LocalDate contractEndDate,
        LocalDate probationEndDate,
        UUID departmentId,
        UUID positionId,
        UUID managerId,
        @Size(max = 200) String workLocation,

        // Financial
        BigDecimal baseSalary,
        @Size(max = 3) String salaryCurrency,
        @Size(max = 200) String bankName,
        @Size(max = 100) String bankAccount,
        @Size(max = 50) String socialInsuranceNumber,

        // Status
        @Size(max = 20) String status,
        LocalDate terminationDate,
        @Size(max = 500) String terminationReason,

        // System access (create-only)
        Boolean createLogin,
        @Size(max = 50) String loginUsername,
        @Email @Size(max = 150) String loginEmail,
        Set<UUID> roleIds
) {}