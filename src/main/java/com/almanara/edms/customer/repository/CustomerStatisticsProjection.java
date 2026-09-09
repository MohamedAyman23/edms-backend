package com.almanara.edms.customer.repository;

import java.math.BigDecimal;

public interface CustomerStatisticsProjection {

    Long getTotalOrders();

    BigDecimal getTotalOrderValue();
}