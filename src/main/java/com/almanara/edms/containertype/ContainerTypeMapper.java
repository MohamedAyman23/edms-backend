package com.almanara.edms.containertype;

import com.almanara.edms.containertype.dto.ContainerTypeRequest;
import com.almanara.edms.containertype.dto.ContainerTypeResponse;
import com.almanara.edms.containertype.entity.ContainerType;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface ContainerTypeMapper extends EntityMapper<ContainerType, ContainerTypeResponse, ContainerTypeRequest> {

    @Override
    ContainerTypeResponse toResponse(ContainerType entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    ContainerType toEntity(ContainerTypeRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    void updateEntityFromRequest(ContainerTypeRequest request, @MappingTarget ContainerType entity);
}
