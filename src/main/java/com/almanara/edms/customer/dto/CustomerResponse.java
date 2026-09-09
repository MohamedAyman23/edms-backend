package com.almanara.edms.customer.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CustomerResponse(

        UUID id,

        String customerCode,

        String companyName,

        String country,

        String city,

        String address,

        String contactPerson,

        String email,

        String phone,

        String taxNumber,

        String preferredCurrency,

        String preferredPaymentTerms,

        String preferredIncoterm,

        boolean active,

        long totalOrders,

        BigDecimal totalOrderValue,

        Instant createdAt,

        Instant updatedAt,

        String createdBy,

        String updatedBy

) {
}