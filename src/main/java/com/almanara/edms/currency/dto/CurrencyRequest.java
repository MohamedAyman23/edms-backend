package com.almanara.edms.currency.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record CurrencyRequest(
        @NotBlank @Size(max = 3)
        String code,
        @NotBlank @Size(max = 100)
        String name,
        BigDecimal exchangeRate
) {
}
