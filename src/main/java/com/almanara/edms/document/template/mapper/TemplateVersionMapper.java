package com.almanara.edms.document.template.mapper;

import com.almanara.edms.document.template.dto.TemplateVersionRequest;
import com.almanara.edms.document.template.dto.TemplateVersionResponse;
import com.almanara.edms.document.template.entity.TemplateVersion;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface TemplateVersionMapper {

    @Mapping(target = "templateId", source = "template.id")
    @Mapping(target = "templateName", source = "template.name")
    @Mapping(target = "originalStorageKey", source = "originalStorageKey")
    @Mapping(target = "signatureId", source = "signature.id")
    @Mapping(target = "signatureLabel", source = "signature.label")
    TemplateVersionResponse toResponse(TemplateVersion entity);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "template", ignore = true)
    @Mapping(target = "versionNumber", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "publishedAt", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "originalStorageKey", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "signature", ignore = true) // resolved and set explicitly by the service
    TemplateVersion toEntity(TemplateVersionRequest request);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "template", ignore = true)
    @Mapping(target = "versionNumber", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "publishedAt", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "originalStorageKey", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "signature", ignore = true) // resolved and set explicitly by the service
    void updateEntityFromRequest(TemplateVersionRequest request, @MappingTarget TemplateVersion entity);
}