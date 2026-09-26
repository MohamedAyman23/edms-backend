package com.almanara.edms.finance.paymentmethod.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.finance.paymentmethod.dto.PaymentMethodRequest;
import com.almanara.edms.finance.paymentmethod.dto.PaymentMethodResponse;
import com.almanara.edms.finance.paymentmethod.entity.PaymentMethod;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;

/**
 * NOTE on nullValuePropertyMappingStrategy = IGNORE (added below):
 *
 * Without this, MapStruct's default is SET_TO_NULL — any field the client
 * omits from a PaymentMethodRequest (which deserializes a missing JSON key
 * the same as an explicit null, since PaymentMethodRequest is a plain
 * record with no field-presence tracking) gets written as null onto the
 * existing entity in updateEntityFromRequest, even for fields that were
 * never meant to be cleared.
 *
 * This was only "invisible" for requiresReference because it's a primitive
 * boolean — MapStruct can't assign null to a primitive, so it silently
 * skips the assignment instead. Reference-typed fields (sortOrder as
 * Integer, description as String, etc.) had no such protection: an update
 * request that only sent {code, name} would null out sortOrder (which
 * crashes on the NOT NULL constraint) AND silently null out description
 * (which doesn't crash — it just quietly loses data).
 *
 * IGNORE makes updateEntityFromRequest behave as a real partial update:
 * a field absent/null in the request leaves the existing entity value
 * untouched, matching how `code` was already deliberately protected via
 * an explicit ignore = true. Trade-off: since PaymentMethodRequest can't
 * distinguish "field omitted" from "field explicitly set to null", this
 * also means a client can no longer intentionally clear an optional field
 * (e.g. description) via this endpoint — every null now means "leave it
 * alone". If explicit clearing needs to be supported later, that requires
 * a presence-aware wrapper (e.g. JsonNullable<T>) on the request DTO
 * instead of a plain nullable field.
 *
 * toEntity (create) is unaffected in practice: there's no existing value
 * to "preserve" on a brand-new entity, so a null source field ends up null
 * either way. toResponse is also unaffected: PaymentMethodResponse is a
 * record, so MapStruct must supply every constructor argument regardless
 * of this strategy — there's no setter to skip.
 */
@Mapper(componentModel = "spring", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
public interface PaymentMethodMapper
        extends EntityMapper<PaymentMethod, PaymentMethodResponse, PaymentMethodRequest> {

    @Override
    PaymentMethodResponse toResponse(PaymentMethod entity);

    /**
     * Create: {@code code} is ignored — the service assigns it.
     */
    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "code", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    PaymentMethod toEntity(PaymentMethodRequest request);

    /**
     * Update: {@code code} is IGNORED — immutable once assigned.
     *
     * All other fields now use the mapper-level
     * nullValuePropertyMappingStrategy = IGNORE (see the interface-level
     * note above): a null/omitted field in the request leaves the
     * existing entity's value untouched rather than overwriting it.
     */
    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "code", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "sortOrder", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "requiresReference", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(PaymentMethodRequest request, @MappingTarget PaymentMethod entity);
}