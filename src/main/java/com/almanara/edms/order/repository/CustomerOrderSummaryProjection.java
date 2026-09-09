package com.almanara.edms.order.repository;

import com.almanara.edms.order.entity.OrderStatus;
import com.almanara.edms.order.entity.OrderType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public interface CustomerOrderSummaryProjection {

    UUID getId();

    String getOrderNumber();

    OrderType getOrderType();

    OrderStatus getStatus();

    String getCurrency();

    BigDecimal getTotalAmount();

    Instant getOrderedAt();
}