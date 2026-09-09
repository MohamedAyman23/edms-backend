package com.almanara.edms.customer.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public interface CustomerWithStatisticsProjection {

    UUID getId();

    String getCustomerCode();

    String getCompanyName();

    String getCountry();

    String getCity();

    String getEmail();

    String getPhone();

    String getPreferredCurrency();

    long getTotalOrders();

    BigDecimal getTotalOrderValue();

    Instant getCreatedAt();

    Instant getUpdatedAt();
}