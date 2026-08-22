package com.almanara.edms.document.template;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.document.template.dto.DocumentTemplateRequest;
import com.almanara.edms.document.template.dto.DocumentTemplateResponse;
import com.almanara.edms.document.template.entity.DocumentTemplate;
import com.almanara.edms.document.type.entity.DocumentType;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;

import java.util.UUID;

@Mapper(componentModel = "spring")
public interface DocumentTemplateMapper
        extends EntityMapper<DocumentTemplate, DocumentTemplateResponse, DocumentTemplateRequest> {

    @Override
    @Mapping(target = "documentTypeId", source = "documentType.id")
    @Mapping(target = "documentTypeCode", source = "documentType.code")
    DocumentTemplateResponse toResponse(DocumentTemplate entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "templateVersion", ignore = true)
    @Mapping(target = "documentType", source = "documentTypeId", qualifiedByName = "toDocumentType")
    DocumentTemplate toEntity(DocumentTemplateRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "templateVersion", ignore = true)
    @Mapping(target = "documentType", source = "documentTypeId", qualifiedByName = "toDocumentType")
    void updateEntityFromRequest(DocumentTemplateRequest request, @MappingTarget DocumentTemplate entity);

    @Named("toDocumentType")
    default DocumentType toDocumentType(UUID id) {
        if (id == null)
            return null;
        DocumentType dt = new DocumentType();
        dt.setId(id);
        return dt;
    }
}