package com.almanara.edms.document.selection;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.document.selection.dto.DocumentSelectionRequest;
import com.almanara.edms.document.selection.dto.DocumentSelectionResponse;
import com.almanara.edms.document.selection.entity.DocumentSelection;

@Mapper(componentModel = "spring")
public interface DocumentSelectionMapper
        extends EntityMapper<DocumentSelection, DocumentSelectionResponse, DocumentSelectionRequest> {

    @Override
    @Mapping(target = "generatedDocumentId", source = "generatedDocument.id")
    DocumentSelectionResponse toResponse(DocumentSelection entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    // generatedDocument is intentionally NOT mapped here. Building a transient
    // GeneratedDocument stub (new GeneratedDocument() + setId()) causes Hibernate
    // to throw PropertyValueException ("uninitialized version value") because the
    // stub has an assigned id but no version and isn't managed by the persistence
    // context. Resolving the association is the service's job:
    // DocumentSelectionService
    // sets it via generatedDocumentRepository.getReferenceById(), which returns a
    // proper managed proxy.
    @Mapping(target = "generatedDocument", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    DocumentSelection toEntity(DocumentSelectionRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    // Same reasoning as toEntity above — generatedDocument is resolved and set
    // explicitly in DocumentSelectionService, not here.
    @Mapping(target = "generatedDocument", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    void updateEntityFromRequest(DocumentSelectionRequest request, @MappingTarget DocumentSelection entity);
}