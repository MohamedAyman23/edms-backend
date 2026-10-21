package com.almanara.edms.freightforwarder;

import com.almanara.edms.freightforwarder.dto.FreightForwarderRequest;
import com.almanara.edms.freightforwarder.dto.FreightForwarderResponse;
import com.almanara.edms.freightforwarder.entity.FreightForwarder;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;

/**
 * Mapper for FreightForwarder entities.
 */
@Mapper(componentModel = "spring")
public interface FreightForwarderMapper
        extends EntityMapper<FreightForwarder, FreightForwarderResponse, FreightForwarderRequest> {

    @Override
    FreightForwarderResponse toResponse(FreightForwarder entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true) // ignore userStatus when creating entity from request
    FreightForwarder toEntity(FreightForwarderRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(FreightForwarderRequest request, @MappingTarget FreightForwarder entity);
}