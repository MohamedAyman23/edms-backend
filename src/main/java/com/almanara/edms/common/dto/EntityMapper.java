package com.almanara.edms.common.dto;

import org.mapstruct.MappingTarget;

public interface EntityMapper<E, RES, REQ> {

    RES toResponse(E entity);

    E toEntity(REQ request);

    /** Applies request fields onto an existing managed entity (used by update). Implementations must ignore id/audit fields. */
    void updateEntityFromRequest(REQ request, @MappingTarget E entity);
}
