package com.almanara.edms.shipment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public record ContainerRequest(
    @NotNull UUID shipmentId,
    @NotBlank @Size(max = 20) String containerNumber,
    UUID containerTypeId,
    @Size(max = 50) String sealNumber,
    BigDecimal weightKg,
    BigDecimal volumeCbm
) {}