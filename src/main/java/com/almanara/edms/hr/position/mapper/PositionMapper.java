package com.almanara.edms.hr.position.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.hr.position.dto.PositionRequest;
import com.almanara.edms.hr.position.dto.PositionResponse;
import com.almanara.edms.hr.position.entity.Position;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface PositionMapper extends EntityMapper<Position, PositionResponse, PositionRequest> {

    @Override
    PositionResponse toResponse(Position entity);

    /**
     * Create: {@code code} assigned by the service after this method runs.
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
    Position toEntity(PositionRequest request);

    /**
     * Update: {@code code} is IGNORED — immutable once assigned.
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
    void updateEntityFromRequest(PositionRequest request, @MappingTarget Position entity);
}