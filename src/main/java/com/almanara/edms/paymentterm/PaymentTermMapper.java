package com.almanara.edms.paymentterm;

import com.almanara.edms.paymentterm.dto.PaymentTermRequest;
import com.almanara.edms.paymentterm.dto.PaymentTermResponse;
import com.almanara.edms.paymentterm.entity.PaymentTerm;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface PaymentTermMapper extends EntityMapper<PaymentTerm, PaymentTermResponse, PaymentTermRequest> {

    @Override
    PaymentTermResponse toResponse(PaymentTerm entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    PaymentTerm toEntity(PaymentTermRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(PaymentTermRequest request, @MappingTarget PaymentTerm entity);
}
