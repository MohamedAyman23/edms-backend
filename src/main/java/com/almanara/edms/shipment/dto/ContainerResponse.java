package com.almanara.edms.shipment.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ContainerResponse(
        UUID id,
        UUID shipmentId,
        String containerNumber,
        UUID containerTypeId,
        String containerTypeCode,
        String containerTypeDescription,
        String sealNumber,
        BigDecimal grossWeight,
        BigDecimal netWeight,
        BigDecimal volumeCbm,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy
) {}