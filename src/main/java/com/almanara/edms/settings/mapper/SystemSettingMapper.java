package com.almanara.edms.settings.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.settings.dto.SystemSettingRequest;
import com.almanara.edms.settings.dto.SystemSettingResponse;
import com.almanara.edms.settings.entity.SystemSetting;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface SystemSettingMapper extends EntityMapper<SystemSetting, SystemSettingResponse, SystemSettingRequest> {

    @Override
    SystemSettingResponse toResponse(SystemSetting entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    SystemSetting toEntity(SystemSettingRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    void updateEntityFromRequest(SystemSettingRequest request, @MappingTarget SystemSetting entity);
}