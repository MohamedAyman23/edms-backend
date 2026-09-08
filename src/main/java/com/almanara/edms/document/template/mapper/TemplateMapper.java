package com.almanara.edms.document.template.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.document.template.dto.TemplateRequest;
import com.almanara.edms.document.template.dto.TemplateResponse;
import com.almanara.edms.document.template.entity.Template;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface TemplateMapper extends EntityMapper<Template, TemplateResponse, TemplateRequest> {

    @Override
    @Mapping(target = "documentTypeId", source = "documentType.id")
    @Mapping(target = "documentTypeCode", source = "documentType.code")
    @Mapping(target = "publishedVersionId", source = "publishedVersion.id")
    TemplateResponse toResponse(Template entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "documentType", ignore = true)
    @Mapping(target = "publishedVersion", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    Template toEntity(TemplateRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "documentType", ignore = true)
    @Mapping(target = "publishedVersion", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    void updateEntityFromRequest(TemplateRequest request, @MappingTarget Template entity);
}