package com.almanara.edms.shipment.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.shipment.dto.GovernmentFileRequest;
import com.almanara.edms.shipment.dto.GovernmentFileResponse;
import com.almanara.edms.shipment.entity.GovernmentFile;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;

@Mapper(componentModel = "spring")
public interface GovernmentFileMapper
        extends EntityMapper<GovernmentFile, GovernmentFileResponse, GovernmentFileRequest> {

    @Override
    @Mapping(target = "shipmentId", source = "shipment.id")
    @Mapping(target = "fileType", source = "fileType")
    @Mapping(target = "fileName", source = "fileName")
    @Mapping(target = "downloadUrl", ignore = true) // set by service
    GovernmentFileResponse toResponse(GovernmentFile entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "shipment", ignore = true) // set by service
    @Mapping(target = "storageKey", ignore = true) // set by service
    @Mapping(target = "mimeType", ignore = true) // set by service
    @Mapping(target = "fileSize", ignore = true) // set by service
    @Mapping(target = "fileType", source = "fileType", qualifiedByName = "toFileType")
    GovernmentFile toEntity(GovernmentFileRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "shipment", ignore = true) // set by service
    @Mapping(target = "storageKey", ignore = true) // set by service
    @Mapping(target = "mimeType", ignore = true) // set by service
    @Mapping(target = "fileSize", ignore = true) // set by service
    @Mapping(target = "fileType", source = "fileType", qualifiedByName = "toFileType")
    void updateEntityFromRequest(GovernmentFileRequest request, @MappingTarget GovernmentFile entity);

    @Named("toFileType")
    default GovernmentFile.FileType toFileType(String type) {
        if (type == null)
            return null;
        return GovernmentFile.FileType.valueOf(type.toUpperCase());
    }
}