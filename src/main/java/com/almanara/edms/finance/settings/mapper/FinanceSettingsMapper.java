package com.almanara.edms.finance.settings.mapper;

import com.almanara.edms.finance.settings.dto.FinanceSettingsRequest;
import com.almanara.edms.finance.settings.dto.FinanceSettingsResponse;
import com.almanara.edms.finance.settings.entity.FinanceSettings;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

/**
 * Singleton settings — no EntityMapper inheritance because there's
 * no REQ-to-entity creation path (the row is seeded by migration,
 * not by API). Only toResponse and updateEntityFromRequest.
 */
@Mapper(componentModel = "spring")
public interface FinanceSettingsMapper {

    FinanceSettingsResponse toResponse(FinanceSettings entity);

    /**
     * Applies the request onto the existing settings row. Ignores
     * all audit/id fields — those are managed by JPA auditing.
     */
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    void updateEntityFromRequest(FinanceSettingsRequest request, @MappingTarget FinanceSettings entity);
}