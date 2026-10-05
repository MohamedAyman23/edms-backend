package com.almanara.edms.order.dto;

import java.util.List;
import java.util.UUID;

import com.almanara.edms.order.entity.OrderType;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record OrderRequest(

        @Size(max = 50) String orderNumber,

        @NotNull(groups = CustomerRequired.class) UUID customerId,

        @NotNull OrderType orderType,

        @NotBlank @Size(max = 10) String currency,

        @Size(max = 2000) String notes,

        @Valid List<OrderItemRequest> items

) {

    /**
     * Validation group for the customer ID: required when creating an order for an existing customer and when
     * updating, but not for the order part of "create order with a new customer", which has no customer yet.
     */
    public interface CustomerRequired {
    }
}