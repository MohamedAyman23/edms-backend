package com.almanara.edms.product;

import com.almanara.edms.product.dto.ProductRequest;
import com.almanara.edms.product.dto.ProductResponse;
import com.almanara.edms.product.entity.Product;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

/**
 * Mapper for Product entities.
 */
@Mapper(componentModel = "spring")
public interface ProductMapper extends EntityMapper<Product, ProductResponse, ProductRequest> {

    @Override
    ProductResponse toResponse(Product entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    Product toEntity(ProductRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    void updateEntityFromRequest(ProductRequest request, @MappingTarget Product entity);
}