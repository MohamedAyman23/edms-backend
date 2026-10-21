package com.almanara.edms.notifyparty;

import com.almanara.edms.notifyparty.dto.NotifyPartyRequest;
import com.almanara.edms.notifyparty.dto.NotifyPartyResponse;
import com.almanara.edms.notifyparty.entity.NotifyParty;
import com.almanara.edms.common.dto.EntityMapper;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;

/**
 * Mapper for NotifyParty entities.
 */
@Mapper(componentModel = "spring")
public interface NotifyPartyMapper extends EntityMapper<NotifyParty, NotifyPartyResponse, NotifyPartyRequest> {

    @Override
    NotifyPartyResponse toResponse(NotifyParty entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true) // ignore userStatus when creating entity from request
    NotifyParty toEntity(NotifyPartyRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(NotifyPartyRequest request, @MappingTarget NotifyParty entity);
}