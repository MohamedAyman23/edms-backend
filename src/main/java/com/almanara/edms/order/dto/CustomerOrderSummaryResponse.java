package com.almanara.edms.order.dto;

import com.almanara.edms.order.entity.OrderStatus;
import com.almanara.edms.order.entity.OrderType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CustomerOrderSummaryResponse(

        UUID id,

        String orderNumber,

        OrderType orderType,

        OrderStatus status,

        String currency,

        BigDecimal totalAmount,

        Instant orderedAt

) {
}