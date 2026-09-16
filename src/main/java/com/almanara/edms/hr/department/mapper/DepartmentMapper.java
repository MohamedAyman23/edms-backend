package com.almanara.edms.hr.department.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.hr.department.dto.DepartmentRequest;
import com.almanara.edms.hr.department.dto.DepartmentResponse;
import com.almanara.edms.hr.department.entity.Department;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface DepartmentMapper extends EntityMapper<Department, DepartmentResponse, DepartmentRequest> {

    /** managerName is set by the service during enrichment. */
    @Override
    @Mapping(target = "managerName", ignore = true)
    DepartmentResponse toResponse(Department entity);

    /**
     * Create: {@code code} is ignored here because the SERVICE assigns it
     * (either user-provided or auto-generated) after this method runs.
     */
    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "code", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    Department toEntity(DepartmentRequest request);

    /**
     * Update: {@code code} is IGNORED — immutable once assigned. Historical
     * documents and audit logs reference the code as a business identifier;
     * allowing it to change would silently invalidate them.
     */
    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "code", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    void updateEntityFromRequest(DepartmentRequest request, @MappingTarget Department entity);
}