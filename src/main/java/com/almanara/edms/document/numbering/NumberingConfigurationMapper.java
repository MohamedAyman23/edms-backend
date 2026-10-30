package com.almanara.edms.document.numbering;

import org.mapstruct.Condition;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationRequest;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationResponse;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;

@Mapper(componentModel = "spring")
public interface NumberingConfigurationMapper extends EntityMapper<NumberingConfiguration, NumberingConfigurationResponse, NumberingConfigurationRequest> {

    @Override
    @Mapping(target = "documentTypeId", source = "documentType.id")
    @Mapping(target = "documentTypeCode", source = "documentType.code")
    NumberingConfigurationResponse toResponse(NumberingConfiguration entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "currentSequence", ignore = true)
    // documentType is intentionally NOT mapped here. Building a transient
    // DocumentType stub (new DocumentType() + setId()) causes Hibernate to
    // throw PropertyValueException ("uninitialized version value") because
    // the stub has an assigned id but no version and isn't managed by the
    // persistence context. Resolving the association is the service's job:
    // NumberingService sets it via documentTypeRepository.getReferenceById(),
    // which returns a proper managed proxy.
    @Mapping(target = "documentType", ignore = true)
    @Mapping(target = "resetPolicy", source = "resetPolicy", qualifiedByName = "toResetPolicy")
    @Mapping(target = "numberFormat", source = "numberFormat", qualifiedByName = "toNumberFormat")
    @Mapping(target = "userStatus", ignore = true)
    NumberingConfiguration toEntity(NumberingConfigurationRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    
    @Mapping(target = "currentSequence", ignore = true)
    // Same reasoning as toEntity above — documentType is resolved and set
    // explicitly in NumberingService, not here.
    @Mapping(target = "documentType", ignore = true)
    // An omitted (null or blank) policy keeps the stored one; NEVER is only the default of a new configuration
    // (toEntity).
    @Mapping(target = "resetPolicy", source = "resetPolicy", qualifiedByName = "toResetPolicy",
            conditionQualifiedByName = "resetPolicyProvided",
            nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    // Spec 015 FR-N13: like the reset policy, an omitted (null or blank) format keeps the stored one (NOT NULL column).
    @Mapping(target = "numberFormat", source = "numberFormat", qualifiedByName = "toNumberFormat",
            conditionQualifiedByName = "resetPolicyProvided",
            nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "sequenceStart", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "padding", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(NumberingConfigurationRequest request, @MappingTarget NumberingConfiguration entity);

    @Condition
    @Named("resetPolicyProvided")
    default boolean resetPolicyProvided(String value) {
        return value != null && !value.isBlank();
    }

    @Named("toResetPolicy")
    default NumberingConfiguration.ResetPolicy toResetPolicy(String value) {
        // Unset is a legitimate "use the default" case; a garbage,
        // non-blank value is a typo and should fail loudly rather than
        // silently produce NEVER — wrong reset behavior on document
        // numbering is a compliance-relevant mistake, not a cosmetic one.
        if (value == null || value.isBlank()) {
            return NumberingConfiguration.ResetPolicy.NEVER;
        }
        try {
            return NumberingConfiguration.ResetPolicy.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Invalid reset policy: " + value + ". Must be one of NEVER, YEARLY, MONTHLY.");
        }
    }

    /** Unset means COMPACT for a new configuration (D15-01: DASHED is opt-in); an unknown value is a 400. */
    @Named("toNumberFormat")
    default NumberingConfiguration.NumberFormat toNumberFormat(String value) {
        if (value == null || value.isBlank()) {
            return NumberingConfiguration.DEFAULT_NUMBER_FORMAT;
        }
        try {
            return NumberingConfiguration.NumberFormat.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid number format: " + value + ". Must be one of COMPACT, DASHED.");
        }
    }
}