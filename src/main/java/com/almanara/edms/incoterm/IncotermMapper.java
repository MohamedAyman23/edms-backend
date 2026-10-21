package com.almanara.edms.incoterm;

import com.almanara.edms.incoterm.dto.IncotermRequest;
import com.almanara.edms.incoterm.dto.IncotermResponse;
import com.almanara.edms.incoterm.entity.Incoterm;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;

/**
 * Mapper for Incoterm entities.
 */
@Mapper(componentModel = "spring")
public interface IncotermMapper extends EntityMapper<Incoterm, IncotermResponse, IncotermRequest> {

    @Override
    IncotermResponse toResponse(Incoterm entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    Incoterm toEntity(IncotermRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(IncotermRequest request, @MappingTarget Incoterm entity);
}