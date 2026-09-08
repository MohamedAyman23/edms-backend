package com.almanara.edms.email.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.email.dto.EmailTemplateRequest;
import com.almanara.edms.email.dto.EmailTemplateResponse;
import com.almanara.edms.email.entity.EmailTemplate;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface EmailTemplateMapper extends EntityMapper<EmailTemplate, EmailTemplateResponse, EmailTemplateRequest> {

    @Override
    EmailTemplateResponse toResponse(EmailTemplate entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    EmailTemplate toEntity(EmailTemplateRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    void updateEntityFromRequest(EmailTemplateRequest request, @MappingTarget EmailTemplate entity);
}