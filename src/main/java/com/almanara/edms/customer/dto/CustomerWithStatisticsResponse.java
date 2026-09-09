package com.almanara.edms.customer.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CustomerWithStatisticsResponse(
        UUID id,
        String customerCode,
        String companyName,
        String country,
        String city,
        String email,
        String phone,
        String preferredCurrency,
        long totalOrders,
        BigDecimal totalOrderValue,
        Instant createdAt,
        Instant updatedAt
) {}
