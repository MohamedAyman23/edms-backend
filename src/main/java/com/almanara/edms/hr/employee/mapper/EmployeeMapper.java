package com.almanara.edms.hr.employee.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.hr.employee.dto.EmployeeRequest;
import com.almanara.edms.hr.employee.dto.EmployeeResponse;
import com.almanara.edms.hr.employee.entity.Employee;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface EmployeeMapper extends EntityMapper<Employee, EmployeeResponse, EmployeeRequest> {

    @Override
    @Mapping(target = "departmentName", ignore = true)
    @Mapping(target = "positionName", ignore = true)
    @Mapping(target = "managerName", ignore = true)
    @Mapping(target = "username", ignore = true)
    EmployeeResponse toResponse(Employee entity);

    /**
     * Create: {@code employeeCode} assigned by the service (either
     * user-provided or auto-generated); {@code userId} set by the service
     * when the createLogin flag is true.
     */
    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "employeeCode", ignore = true)
    @Mapping(target = "userId", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    Employee toEntity(EmployeeRequest request);

    /**
     * Update: {@code employeeCode} IGNORED — immutable once assigned.
     * {@code userId} IGNORED — login linkage is managed through dedicated
     * service operations, not through a general-purpose update.
     */
    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "employeeCode", ignore = true)
    @Mapping(target = "userId", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "employmentType", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "salaryCurrency", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "status", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(EmployeeRequest request, @MappingTarget Employee entity);
}