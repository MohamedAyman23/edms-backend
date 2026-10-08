package com.almanara.edms.product;

import com.almanara.edms.product.dto.ProductRequest;
import com.almanara.edms.product.dto.ProductResponse;
import com.almanara.edms.product.entity.Product;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;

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
    // ProductService.update applies a new, validated code itself; copying the request value would null or blank it
    @Mapping(target = "productCode", ignore = true)
    // optional in the request, NOT NULL on the entity: omitting it keeps the current status
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(ProductRequest request, @MappingTarget Product entity);
}