package com.almanara.edms.certificatetype;

import com.almanara.edms.certificatetype.dto.CertificateTypeRequest;
import com.almanara.edms.certificatetype.dto.CertificateTypeResponse;
import com.almanara.edms.certificatetype.entity.CertificateType;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface CertificateTypeMapper
        extends EntityMapper<CertificateType, CertificateTypeResponse, CertificateTypeRequest> {

    @Override
    CertificateTypeResponse toResponse(CertificateType entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    CertificateType toEntity(CertificateTypeRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(CertificateTypeRequest request, @MappingTarget CertificateType entity);
}
