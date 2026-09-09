package com.almanara.edms.customer;

import com.almanara.edms.customer.dto.CustomerRequest;
import com.almanara.edms.customer.dto.CustomerResponse;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface CustomerMapper extends EntityMapper<Customer, CustomerResponse, CustomerRequest> {

    @Override
    @Mapping(target = "totalOrders", ignore = true)
    @Mapping(target = "totalOrderValue", ignore = true)
    CustomerResponse toResponse(Customer entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "customerCode", ignore = true) // Prevent overwriting with null
    @Mapping(target = "userStatus", ignore = true)
    Customer toEntity(CustomerRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "customerCode", ignore = true) // Prevent overwriting with null
    void updateEntityFromRequest(CustomerRequest request, @MappingTarget Customer entity);
}