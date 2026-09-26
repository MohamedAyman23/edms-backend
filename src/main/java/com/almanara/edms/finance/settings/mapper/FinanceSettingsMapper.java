package com.almanara.edms.finance.settings.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;

import com.almanara.edms.finance.settings.dto.FinanceSettingsRequest;
import com.almanara.edms.finance.settings.dto.FinanceSettingsResponse;
import com.almanara.edms.finance.settings.entity.FinanceSettings;

@Mapper(componentModel = "spring")
public interface FinanceSettingsMapper {

    FinanceSettingsResponse toResponse(FinanceSettings entity);

    /**
     * Applies the request onto the existing settings row.
     *
     * {@code fiscalYearStartMonth} uses IGNORE-on-null because the DB
     * column is NOT NULL — a request that omits the field must leave
     * the existing value in place, not overwrite it with null. Without
     * this, PUT requests with a partial body produce a 500 from the
     * NOT NULL constraint.
     *
     * {@code defaultVatRate} and {@code defaultPaymentTermsDays} map
     * normally: their columns are nullable, and clearing them to null
     * through the API is a legitimate configuration ("no default").
     */
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "fiscalYearStartMonth",
             nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(FinanceSettingsRequest request, @MappingTarget FinanceSettings entity);
}