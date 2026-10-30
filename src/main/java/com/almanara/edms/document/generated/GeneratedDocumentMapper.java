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
    @Mapping(target = "templateVersionId", source = "templateVersion.id")
    @Mapping(target = "shipmentId", source = "shipment.id")
    @Mapping(target = "shipmentNumber", source = "shipment.shipmentNumber")
    @Mapping(target = "downloadFileName", expression = "java(GeneratedDocumentFileNames.of(entity))")
    GeneratedDocumentResponse toResponse(GeneratedDocument entity);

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
    @Mapping(target = "templateVersion", ignore = true)
    @Mapping(target = "shipment", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "generationStatus", ignore = true)
    @Mapping(target = "generationAttempts", ignore = true)
    @Mapping(target = "generationError", ignore = true)
    // ===== Removed "ignore = true" so MapStruct maps it =====
    @Mapping(target = "runtimeValues", source = "runtimeValues")
    @Mapping(target = "fileName", ignore = true)
    @Mapping(target = "storageKey", ignore = true)
    @Mapping(target = "fileSize", ignore = true)
    @Mapping(target = "mimeType", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "synced", ignore = true)
    @Mapping(target = "dataSnapshot", ignore = true)
    @Mapping(target = "bulkGenerated", ignore = true)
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
    @Mapping(target = "templateVersion", ignore = true)
    @Mapping(target = "shipment", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "generationStatus", ignore = true)
    @Mapping(target = "generationAttempts", ignore = true)
    @Mapping(target = "generationError", ignore = true)
    @Mapping(target = "fileName", ignore = true)
    @Mapping(target = "storageKey", ignore = true)
    @Mapping(target = "fileSize", ignore = true)
    @Mapping(target = "mimeType", ignore = true)
    @Mapping(target = "userStatus", ignore = true) // ignore userStatus when updating entity from request
    @Mapping(target = "documentNumber", ignore = true) // allocated by the numbering service; immutable
    // ===== CHANGED: Removed "ignore = true" so MapStruct maps it =====
    // The loaded map can be the converter's immutable Map.of() (NULL column) and Hibernate may not see an in-place
    // change, so the update replaces the map instead of letting MapStruct clear() and putAll() into it.
    @Mapping(target = "runtimeValues", expression = "java(request.runtimeValues() == null ? null : "
            + "new java.util.LinkedHashMap<String, String>(request.runtimeValues()))")
    @Mapping(target = "synced", ignore = true)
    @Mapping(target = "dataSnapshot", ignore = true)
    @Mapping(target = "bulkGenerated", ignore = true)
    void updateEntityFromRequest(GeneratedDocumentRequest request, @MappingTarget GeneratedDocument entity);
}