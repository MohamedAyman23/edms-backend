package com.almanara.edms.finance.paymentmethod.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Create/update payload for a payment method.
 *
 * {@code code} is OPTIONAL. When null or blank on create, the service
 * generates a sequential PAYM-NNN code. On update, code is immutable.
 */
public record PaymentMethodRequest(
        @Size(max = 20) String code,
        @NotBlank @Size(max = 150) String name,
        @Size(max = 500) String description,
        Boolean requiresReference,
        Integer sortOrder
) {}