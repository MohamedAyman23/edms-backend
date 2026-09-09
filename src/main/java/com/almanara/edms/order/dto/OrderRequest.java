package com.almanara.edms.order.dto;

import java.util.List;
import java.util.UUID;

import com.almanara.edms.order.entity.OrderType;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record OrderRequest(

        @Size(max = 50) String orderNumber,

        @NotNull UUID customerId,

        @NotNull OrderType orderType,

        @Size(max = 10) String currency,

        @Size(max = 2000) String notes,

        @Valid List<OrderItemRequest> items

) {
}