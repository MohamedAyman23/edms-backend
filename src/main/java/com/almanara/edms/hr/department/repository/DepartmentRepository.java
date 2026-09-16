package com.almanara.edms.hr.department.repository;

import java.util.Optional;
import java.util.UUID;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.hr.department.entity.Department;

public interface DepartmentRepository extends BaseRepository<Department, UUID> {

    Optional<Department> findByCode(String code);

    boolean existsByCode(String code);
}