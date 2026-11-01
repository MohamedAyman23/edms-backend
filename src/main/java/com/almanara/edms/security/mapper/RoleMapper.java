package com.almanara.edms.security.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.security.dto.RoleRequest;
import com.almanara.edms.security.dto.RoleResponse;
import com.almanara.edms.security.entity.Role;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface RoleMapper extends EntityMapper<Role, RoleResponse, RoleRequest> {

    @Override
    RoleResponse toResponse(Role entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "permissions", ignore = true) // handled in service
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "systemKey", ignore = true) // set by migrations only
    Role toEntity(RoleRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "permissions", ignore = true)
    @Mapping(target = "systemKey", ignore = true)
    void updateEntityFromRequest(RoleRequest request, @MappingTarget Role entity);
}