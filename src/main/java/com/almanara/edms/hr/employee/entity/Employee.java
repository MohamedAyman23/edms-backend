package com.almanara.edms.hr.employee.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.almanara.edms.common.entity.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "employees")
public class Employee extends BaseEntity {

    @Column(name = "employee_code", nullable = false, unique = true, length = 20)
    private String employeeCode;

    // ==================== Personal ====================
    @Column(name = "first_name", nullable = false, length = 100)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 100)
    private String lastName;

    @Column(name = "full_name_ar", length = 200)
    private String fullNameAr;

    @Column(name = "national_id", unique = true, length = 50)
    private String nationalId;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(name = "gender", length = 10)
    private String gender;

    @Column(name = "nationality", length = 100)
    private String nationality;

    @Column(name = "marital_status", length = 20)
    private String maritalStatus;

    @Column(name = "phone", length = 50)
    private String phone;

    @Column(name = "email", length = 150)
    private String email;

    @Column(name = "address", length = 500)
    private String address;

    @Column(name = "emergency_contact_name", length = 150)
    private String emergencyContactName;

    @Column(name = "emergency_contact_phone", length = 50)
    private String emergencyContactPhone;

    // ==================== Employment ====================
    @Column(name = "hire_date", nullable = false)
    private LocalDate hireDate;

    @Column(name = "employment_type", nullable = false, length = 20)
    private String employmentType = "FULL_TIME";

    @Column(name = "contract_end_date")
    private LocalDate contractEndDate;

    @Column(name = "probation_end_date")
    private LocalDate probationEndDate;

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(name = "position_id")
    private UUID positionId;

    @Column(name = "manager_id")
    private UUID managerId;

    @Column(name = "work_location", length = 200)
    private String workLocation;

    // ==================== Financial ====================
    @Column(name = "base_salary", precision = 19, scale = 4)
    private BigDecimal baseSalary;

    @Column(name = "salary_currency", nullable = false, length = 3)
    private String salaryCurrency = "EGP";

    @Column(name = "bank_name", length = 200)
    private String bankName;

    @Column(name = "bank_account", length = 100)
    private String bankAccount;

    @Column(name = "social_insurance_number", length = 50)
    private String socialInsuranceNumber;

    // ==================== System access ====================
    @Column(name = "user_id")
    private UUID userId;

    // ==================== Status ====================
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private EmployeeStatus status = EmployeeStatus.ACTIVE;

    @Column(name = "termination_date")
    private LocalDate terminationDate;

    @Column(name = "termination_reason", length = 500)
    private String terminationReason;

    public enum EmployeeStatus {
        OFFERED,
        ACTIVE,
        ON_LEAVE,
        TERMINATED
    }
}