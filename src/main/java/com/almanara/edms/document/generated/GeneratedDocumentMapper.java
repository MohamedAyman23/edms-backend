package com.almanara.edms.document.generated;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.type.entity.DocumentType;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;

import java.util.UUID;

@Mapper(componentModel = "spring")
public interface GeneratedDocumentMapper
        extends EntityMapper<GeneratedDocument, GeneratedDocumentResponse, GeneratedDocumentRequest> {

    @Override
    @Mapping(target = "documentTypeId", source = "documentType.id")
    @Mapping(target = "documentTypeCode", source = "documentType.code")
    @Mapping(target = "documentTypeName", source = "documentType.name")
    GeneratedDocumentResponse toResponse(GeneratedDocument entity);

    // status intentionally ignored: see GeneratedDocumentRequest.status
    // Javadoc. Status changes must go through
    // GeneratedDocumentService.changeStatus(), the only path that runs
    // validateStatusTransition(). Mapping it here from client input would
    // let PUT /{id} skip that validation entirely.
    //
    // generationStatus/generationAttempts/generationError intentionally
    // ignored for the same reason: this is internal async-pipeline state
    // owned by the outbox/RabbitMQ generation listener via
    // GeneratedDocumentRepository.updateGenerationStatus() /
    // markGenerationSucceeded() / markGenerationFailed(). A client request
    // must never be able to set these directly.
    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "documentVersion", ignore = true)
    @Mapping(target = "documentType", source = "documentTypeId", qualifiedByName = "toDocumentType")
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "generationStatus", ignore = true)
    @Mapping(target = "generationAttempts", ignore = true)
    @Mapping(target = "generationError", ignore = true)
    GeneratedDocument toEntity(GeneratedDocumentRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "documentVersion", ignore = true)
    @Mapping(target = "documentType", source = "documentTypeId", qualifiedByName = "toDocumentType")
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "generationStatus", ignore = true)
    @Mapping(target = "generationAttempts", ignore = true)
    @Mapping(target = "generationError", ignore = true)
    void updateEntityFromRequest(GeneratedDocumentRequest request, @MappingTarget GeneratedDocument entity);

    @Named("toDocumentType")
    default DocumentType toDocumentType(UUID id) {
        if (id == null)
            return null;
        DocumentType dt = new DocumentType();
        dt.setId(id);
        return dt;
    }
}