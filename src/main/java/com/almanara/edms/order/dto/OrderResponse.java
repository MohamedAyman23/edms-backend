package com.almanara.edms.order.dto;

import com.almanara.edms.order.entity.OrderStatus;
import com.almanara.edms.order.entity.OrderType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderResponse(

        UUID id,

        String orderNumber,

        UUID customerId,

        String customerName,

        OrderType orderType,

        OrderStatus status,

        String currency,

        BigDecimal subtotal,

        BigDecimal discountAmount,

        BigDecimal taxAmount,

        BigDecimal totalAmount,

        String notes,

        Instant orderedAt,

        Instant completedAt,

        Instant cancelledAt,

        List<OrderItemResponse> items,

        boolean active,

        Instant createdAt,

        Instant updatedAt,

        String createdBy,

        String updatedBy

) {
}