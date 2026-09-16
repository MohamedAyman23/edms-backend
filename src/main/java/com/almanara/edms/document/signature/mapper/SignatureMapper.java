package com.almanara.edms.document.signature.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.document.signature.dto.SignatureResponse;
import com.almanara.edms.document.signature.dto.UpdateSignatureRequest;
import com.almanara.edms.document.signature.entity.Signature;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

/**
 * MapStruct mapper for signatures.
 *
 * The {@code REQ} type is {@link UpdateSignatureRequest} because that is the
 * only DTO the mapper actually maps from — creation goes through
 * {@code SignatureService.create(String, boolean, MultipartFile)} since the
 * image is a file, not a JSON/DTO field. All "structural" fields
 * (storageKey, mimeType, fileSize, defaultSignature, ownerUsername) are
 * therefore ignored here and set explicitly by the service.
 * @Author: Mohamed Ayman
 * @Comment: This mapper interface is used to convert between the Signature entity and its corresponding DTOs. It uses MapStruct to automatically generate the implementation for mapping fields between the entity and DTOs. The mappings are configured to ignore certain fields that are not relevant for the mapping process, such as storageKey, mimeType, fileSize, defaultSignature, and ownerUsername, which are set explicitly by the service layer.
 * * Don't remove the comments, they are important for understanding the code and its purpose. By mohamed Ayman
 */
@Mapper(componentModel = "spring")
public interface SignatureMapper
        extends EntityMapper<Signature, SignatureResponse, UpdateSignatureRequest> {

    @Override
    @Mapping(target = "imageUrl", ignore = true) // set by service after storage lookup
    SignatureResponse toResponse(Signature entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "storageKey", ignore = true)
    @Mapping(target = "mimeType", ignore = true)
    @Mapping(target = "fileSize", ignore = true)
    @Mapping(target = "defaultSignature", ignore = true)
    @Mapping(target = "ownerUsername", ignore = true)
    Signature toEntity(UpdateSignatureRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "storageKey", ignore = true)
    @Mapping(target = "mimeType", ignore = true)
    @Mapping(target = "fileSize", ignore = true)
    @Mapping(target = "defaultSignature", ignore = true)
    @Mapping(target = "ownerUsername", ignore = true)
    void updateEntityFromRequest(UpdateSignatureRequest request, @MappingTarget Signature entity);
}