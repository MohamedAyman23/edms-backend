package com.almanara.edms.shippingterm;

import com.almanara.edms.shippingterm.dto.ShippingTermRequest;
import com.almanara.edms.shippingterm.dto.ShippingTermResponse;
import com.almanara.edms.shippingterm.entity.ShippingTerm;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface ShippingTermMapper extends EntityMapper<ShippingTerm, ShippingTermResponse, ShippingTermRequest> {

    @Override
    ShippingTermResponse toResponse(ShippingTerm entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    ShippingTerm toEntity(ShippingTermRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(ShippingTermRequest request, @MappingTarget ShippingTerm entity);
}
