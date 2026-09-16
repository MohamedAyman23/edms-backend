package com.almanara.edms.hr.employee.repository;

import java.util.Optional;
import java.util.UUID;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.hr.employee.entity.Employee;

public interface EmployeeRepository extends BaseRepository<Employee, UUID> {

    Optional<Employee> findByEmployeeCode(String employeeCode);

    Optional<Employee> findByUserId(UUID userId);

    boolean existsByEmployeeCode(String employeeCode);

    boolean existsByNationalId(String nationalId);

}