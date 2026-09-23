package com.almanara.edms.bank;

import com.almanara.edms.bank.dto.BankRequest;
import com.almanara.edms.bank.dto.BankResponse;
import com.almanara.edms.bank.entity.Bank;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface BankMapper extends EntityMapper<Bank, BankResponse, BankRequest> {

    @Override
    @Mapping(target = "isPrimary", ignore = true)
    BankResponse toResponse(Bank entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "primary", ignore = true)
    Bank toEntity(BankRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true) // was missing in the original — fixed
    @Mapping(target = "primary", ignore = true)
    void updateEntityFromRequest(BankRequest request, @MappingTarget Bank entity);
}