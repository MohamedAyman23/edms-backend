package com.almanara.edms.shippingmark;

import com.almanara.edms.shippingmark.dto.ShippingMarkTemplateRequest;
import com.almanara.edms.shippingmark.dto.ShippingMarkTemplateResponse;
import com.almanara.edms.shippingmark.entity.ShippingMarkTemplate;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface ShippingMarkTemplateMapper
        extends EntityMapper<ShippingMarkTemplate, ShippingMarkTemplateResponse, ShippingMarkTemplateRequest> {

    @Override
    ShippingMarkTemplateResponse toResponse(ShippingMarkTemplate entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    ShippingMarkTemplate toEntity(ShippingMarkTemplateRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(ShippingMarkTemplateRequest request, @MappingTarget ShippingMarkTemplate entity);
}
