package com.almanara.edms.customsbroker;

import com.almanara.edms.customsbroker.dto.CustomsBrokerRequest;
import com.almanara.edms.customsbroker.dto.CustomsBrokerResponse;
import com.almanara.edms.customsbroker.entity.CustomsBroker;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface CustomsBrokerMapper extends EntityMapper<CustomsBroker, CustomsBrokerResponse, CustomsBrokerRequest> {

    @Override
    CustomsBrokerResponse toResponse(CustomsBroker entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    CustomsBroker toEntity(CustomsBrokerRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    void updateEntityFromRequest(CustomsBrokerRequest request, @MappingTarget CustomsBroker entity);
}
