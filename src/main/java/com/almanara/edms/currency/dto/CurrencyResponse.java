package com.almanara.edms.currency.dto;

import java.math.BigDecimal;

public record CurrencyResponse(
    java.util.UUID id,
    String code,
    String name,
    BigDecimal exchangeRate,
    boolean active,
    java.time.Instant createdAt,
    java.time.Instant updatedAt,
    String createdBy,
    String updatedBy
) {
}
