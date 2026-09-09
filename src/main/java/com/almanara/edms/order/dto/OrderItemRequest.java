package com.almanara.edms.order.dto;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record OrderItemRequest(

        UUID productId,

        @Size(max = 200)
        String productName,

        @Size(max = 20)
        String unitOfMeasure,

        @NotNull
        @DecimalMin(value = "0.0001")
        BigDecimal quantity,

        @NotNull
        @DecimalMin(value = "0.0")
        BigDecimal unitPrice,

        @DecimalMin(value = "0.0")
        BigDecimal discountAmount,

        @DecimalMin(value = "0.0")
        BigDecimal taxAmount,

        @Size(max = 1000)
        String notes

) {
}