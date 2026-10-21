package com.almanara.edms.shipment.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.shipment.dto.ContainerRequest;
import com.almanara.edms.shipment.dto.ContainerResponse;
import com.almanara.edms.shipment.entity.Container;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;

/**
 * Mapper for Container entities.
 */
@Mapper(componentModel = "spring")
public interface ContainerMapper extends EntityMapper<Container, ContainerResponse, ContainerRequest> {

    @Override
    @Mapping(target = "shipmentId", source = "shipment.id")
    @Mapping(target = "containerTypeId", source = "containerType.id")
    @Mapping(target = "containerTypeCode", source = "containerType.code")
    @Mapping(target = "containerTypeDescription", source = "containerType.description")
    ContainerResponse toResponse(Container entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "shipment", ignore = true)
    @Mapping(target = "containerType", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    Container toEntity(ContainerRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "shipment", ignore = true)
    @Mapping(target = "containerType", ignore = true)
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(ContainerRequest request, @MappingTarget Container entity);
}