package com.almanara.edms.order.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record OrderItemResponse(

        UUID id,

        UUID productId,

        String productCode,

        String productName,

        String unitOfMeasure,

        BigDecimal quantity,

        BigDecimal unitPrice,

        BigDecimal discountAmount,

        BigDecimal taxAmount,

        BigDecimal totalAmount,

        String notes

) {
}