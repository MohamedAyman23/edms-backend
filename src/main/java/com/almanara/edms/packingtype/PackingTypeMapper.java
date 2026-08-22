package com.almanara.edms.packingtype;

import com.almanara.edms.packingtype.dto.PackingTypeRequest;
import com.almanara.edms.packingtype.dto.PackingTypeResponse;
import com.almanara.edms.packingtype.entity.PackingType;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

/**
 * Mapper for PackingType entities.
 */
@Mapper(componentModel = "spring")
public interface PackingTypeMapper extends EntityMapper<PackingType, PackingTypeResponse, PackingTypeRequest> {

    @Override
    PackingTypeResponse toResponse(PackingType entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    PackingType toEntity(PackingTypeRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    void updateEntityFromRequest(PackingTypeRequest request, @MappingTarget PackingType entity);
}