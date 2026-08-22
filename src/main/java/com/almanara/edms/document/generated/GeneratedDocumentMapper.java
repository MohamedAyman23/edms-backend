package com.almanara.edms.document.generated;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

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
    //
    // documentType is intentionally NOT mapped here either. Two reasons:
    //   1. Building a transient DocumentType stub (new DocumentType() +
    //      setId()) is the same pattern that caused Hibernate's
    //      "uninitialized version value" PropertyValueException elsewhere
    //      in this codebase (NumberingConfigurationMapper,
    //      DocumentSelectionMapper) — it's only safe by accident here
    //      because create() immediately overwrites it with a managed
    //      entity, and update() flushes as an UPDATE rather than an
    //      INSERT. Best not to rely on that.
    //   2. documentType must be immutable after creation, same as
    //      documentNumber (see class Javadoc on GeneratedDocumentService)
    //      — the document number is generated from the document type's
    //      own numbering sequence, so reassigning the type without
    //      regenerating the number would leave documentNumber pointing at
    //      the wrong type's sequence. GeneratedDocumentService.create()
    //      sets documentType explicitly from the already-validated,
    //      already-loaded entity; GeneratedDocumentService.update()
    //      rejects any request that tries to change it.
    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "documentVersion", ignore = true)
    @Mapping(target = "documentType", ignore = true)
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
    @Mapping(target = "documentType", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "generationStatus", ignore = true)
    @Mapping(target = "generationAttempts", ignore = true)
    @Mapping(target = "generationError", ignore = true)
    void updateEntityFromRequest(GeneratedDocumentRequest request, @MappingTarget GeneratedDocument entity);
}