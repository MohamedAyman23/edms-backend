package com.almanara.edms.inspectioncompany;

import com.almanara.edms.inspectioncompany.dto.InspectionCompanyRequest;
import com.almanara.edms.inspectioncompany.dto.InspectionCompanyResponse;
import com.almanara.edms.inspectioncompany.entity.InspectionCompany;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;

/**
 * Mapper for InspectionCompany entities.
 */
@Mapper(componentModel = "spring")
public interface InspectionCompanyMapper extends EntityMapper<InspectionCompany, InspectionCompanyResponse, InspectionCompanyRequest> {

    @Override
    InspectionCompanyResponse toResponse(InspectionCompany entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true) // ignore userStatus when creating entity from request
    InspectionCompany toEntity(InspectionCompanyRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(InspectionCompanyRequest request, @MappingTarget InspectionCompany entity);
}