package com.almanara.edms.order.dto;

import com.almanara.edms.customer.dto.CustomerRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record CreateOrderWithCustomerRequest(

        @NotNull
        @Valid
        CustomerRequest customer,

        @NotNull
        @Valid
        OrderRequest order

) {
}