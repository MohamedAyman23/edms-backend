package com.almanara.edms.document.selection;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.document.selection.dto.DocumentSelectionRequest;
import com.almanara.edms.document.selection.dto.DocumentSelectionResponse;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;

import java.util.UUID;

@Mapper(componentModel = "spring")
public interface DocumentSelectionMapper extends EntityMapper<DocumentSelection, DocumentSelectionResponse, DocumentSelectionRequest> {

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
    @Mapping(target = "generatedDocument", source = "generatedDocumentId", qualifiedByName = "toGeneratedDocument")
    DocumentSelection toEntity(DocumentSelectionRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "generatedDocument", source = "generatedDocumentId", qualifiedByName = "toGeneratedDocument")
    void updateEntityFromRequest(DocumentSelectionRequest request, @MappingTarget DocumentSelection entity);

    @Named("toGeneratedDocument")
    default GeneratedDocument toGeneratedDocument(UUID id) {
        if (id == null) return null;
        GeneratedDocument doc = new GeneratedDocument();
        doc.setId(id);
        return doc;
    }
}