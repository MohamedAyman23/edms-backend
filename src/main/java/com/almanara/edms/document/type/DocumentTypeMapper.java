package com.almanara.edms.document.type;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.document.type.dto.DocumentTypeRequest;
import com.almanara.edms.document.type.dto.DocumentTypeResponse;
import com.almanara.edms.document.type.entity.DocumentType;

@Mapper(componentModel = "spring")
public interface DocumentTypeMapper
                extends EntityMapper<DocumentType, DocumentTypeResponse, DocumentTypeRequest> {

        @Override
        @Mapping(target = "defaultTemplateId", source = "defaultTemplate.id")
        @Mapping(target = "defaultTemplateName", source = "defaultTemplate.name")
        DocumentTypeResponse toResponse(DocumentType entity);

        @Override
        @Mapping(target = "id", ignore = true)
        @Mapping(target = "code", ignore = true)
        @Mapping(target = "createdAt", ignore = true)
        @Mapping(target = "updatedAt", ignore = true)
        @Mapping(target = "createdBy", ignore = true)
        @Mapping(target = "updatedBy", ignore = true)
        @Mapping(target = "version", ignore = true)
        @Mapping(target = "active", ignore = true)
        @Mapping(target = "userStatus", ignore = true)
        @Mapping(target = "numberingPrefix", ignore = true)
        @Mapping(target = "numberingSuffix", ignore = true)
        @Mapping(target = "numberingPadding", ignore = true)
        @Mapping(target = "numberingSequenceStart", ignore = true)
        @Mapping(target = "resetPolicy", ignore = true)
        @Mapping(target = "defaultTemplate", ignore = true)
        DocumentType toEntity(DocumentTypeRequest request);

        @Override
        @Mapping(target = "id", ignore = true)
        @Mapping(target = "code", ignore = true)
        @Mapping(target = "createdAt", ignore = true)
        @Mapping(target = "updatedAt", ignore = true)
        @Mapping(target = "createdBy", ignore = true)
        @Mapping(target = "updatedBy", ignore = true)
        @Mapping(target = "version", ignore = true)
        @Mapping(target = "active", ignore = true)
        @Mapping(target = "userStatus", ignore = true)
        @Mapping(target = "numberingPrefix", ignore = true)
        @Mapping(target = "numberingSuffix", ignore = true)
        @Mapping(target = "numberingPadding", ignore = true)
        @Mapping(target = "numberingSequenceStart", ignore = true)
        @Mapping(target = "resetPolicy", ignore = true)
        @Mapping(target = "defaultTemplate", ignore = true)
        void updateEntityFromRequest(
                        DocumentTypeRequest request,
                        @MappingTarget DocumentType entity);
}